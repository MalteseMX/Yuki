use std::cell::RefCell;
use std::collections::HashSet;
use std::rc::Rc;
use std::sync::mpsc;
use std::time::{Duration, Instant};

use boa_engine::object::ObjectInitializer;
use boa_engine::property::Attribute;
use boa_engine::{Context, JsArgs, JsError, JsResult, JsString, JsValue, NativeFunction, Source};

use crate::proto::{LogLine, ProgramFinished, RuntimeMessage, ToolCallRequest, ToolCallResponse, runtime_message};

const MAX_LOOP_ITERATIONS: u64 = 100_000;
const MAX_RECURSION_DEPTH: usize = 128;

pub struct ProgramSpec {
    pub code: String,
    pub available_tools: Vec<String>,
    pub timeout_ms: u64,
    pub max_tool_calls: i32,
}

struct BridgeState {
    allowed_tools: HashSet<String>,
    max_tool_calls: i32,
    call_count: i32,
    deadline: Instant,
    out_tx: tokio::sync::mpsc::Sender<Result<RuntimeMessage, tonic::Status>>,
    resp_rx: mpsc::Receiver<ToolCallResponse>,
}

impl BridgeState {
    fn emit_log(&self, level: &str, message: String) {
        let msg = RuntimeMessage {
            payload: Some(runtime_message::Payload::LogLine(LogLine {
                level: level.to_string(),
                message,
            })),
        };
        let _ = self.out_tx.blocking_send(Ok(msg));
    }

    fn call_tool(&mut self, tool_name: &str, arguments_json: String) -> Result<String, String> {
        if !self.allowed_tools.is_empty() && !self.allowed_tools.contains(tool_name) {
            return Err(format!("Tool '{tool_name}' is not available in this PTC sandbox"));
        }
        if self.call_count >= self.max_tool_calls {
            return Err(format!(
                "Exceeded maximum tool call budget ({}) in single PTC program",
                self.max_tool_calls
            ));
        }
        let now = Instant::now();
        if now >= self.deadline {
            return Err("PTC program execution timed out".to_string());
        }

        self.call_count += 1;
        let call_index = self.call_count;

        let req = RuntimeMessage {
            payload: Some(runtime_message::Payload::ToolRequest(ToolCallRequest {
                call_index,
                tool_name: tool_name.to_string(),
                arguments_json,
            })),
        };
        self.out_tx
            .blocking_send(Ok(req))
            .map_err(|_| "Host gRPC stream closed while awaiting tool call".to_string())?;

        let remaining = self.deadline.saturating_duration_since(Instant::now());
        let resp = self
            .resp_rx
            .recv_timeout(remaining)
            .map_err(|_| "Timed out waiting for host tool response".to_string())?;

        if resp.call_index != call_index {
            return Err(format!(
                "Protocol mismatch: expected response for call_index {call_index}, got {}",
                resp.call_index
            ));
        }
        if resp.is_error {
            return Err(resp.output);
        }
        Ok(resp.output)
    }
}

pub fn execute_js_blocking(
    spec: ProgramSpec,
    out_tx: tokio::sync::mpsc::Sender<Result<RuntimeMessage, tonic::Status>>,
    resp_rx: mpsc::Receiver<ToolCallResponse>,
) -> ProgramFinished {
    let timeout = Duration::from_millis(spec.timeout_ms.clamp(500, 60_000));
    let max_calls = spec.max_tool_calls.clamp(1, 50);
    let allowed: HashSet<String> = spec.available_tools.iter().cloned().collect();

    let state = Rc::new(RefCell::new(BridgeState {
        allowed_tools: allowed,
        max_tool_calls: max_calls,
        call_count: 0,
        deadline: Instant::now() + timeout,
        out_tx,
        resp_rx,
    }));

    let mut context = Context::default();
    context
        .runtime_limits_mut()
        .set_loop_iteration_limit(MAX_LOOP_ITERATIONS);
    context
        .runtime_limits_mut()
        .set_recursion_limit(MAX_RECURSION_DEPTH);

    if let Err(err) = install_sandbox_bindings(&mut context, &spec.available_tools, Rc::clone(&state)) {
        let count = state.borrow().call_count;
        return ProgramFinished {
            success: false,
            output: String::new(),
            error: format!("Failed to initialize sandbox bindings: {err}"),
            tool_calls_executed: count,
        };
    }

    let wrapped = wrap_program(&spec.code);
    let eval_res = context.eval(Source::from_bytes(wrapped.as_bytes()));
    let count = state.borrow().call_count;

    match eval_res {
        Ok(value) => {
            let formatted = format_result_value(&value, &mut context);
            ProgramFinished {
                success: true,
                output: formatted,
                error: String::new(),
                tool_calls_executed: count,
            }
        }
        Err(err) => ProgramFinished {
            success: false,
            output: String::new(),
            error: err.to_string(),
            tool_calls_executed: count,
        },
    }
}

fn install_sandbox_bindings(
    context: &mut Context,
    available_tools: &[String],
    state: Rc<RefCell<BridgeState>>,
) -> JsResult<()> {
    // console.log / console.error
    let log_state = Rc::clone(&state);
    let log_fn = unsafe {
        NativeFunction::from_closure(move |_this, args, ctx| {
            let mut parts = Vec::with_capacity(args.len());
            for arg in args {
                parts.push(format_result_value(arg, ctx));
            }
            log_state.borrow().emit_log("info", parts.join(" "));
            Ok(JsValue::undefined())
        })
    };

    let err_state = Rc::clone(&state);
    let err_fn = unsafe {
        NativeFunction::from_closure(move |_this, args, ctx| {
            let mut parts = Vec::with_capacity(args.len());
            for arg in args {
                parts.push(format_result_value(arg, ctx));
            }
            err_state.borrow().emit_log("error", parts.join(" "));
            Ok(JsValue::undefined())
        })
    };

    let console_obj = ObjectInitializer::new(context)
        .function(log_fn, JsString::from("log"), 0)
        .function(err_fn, JsString::from("error"), 0)
        .build();
    context.register_global_property(JsString::from("console"), console_obj, Attribute::all())?;

    // callTool(name, args)
    let call_state = Rc::clone(&state);
    let call_tool_fn = unsafe {
        NativeFunction::from_closure(move |_this, args, ctx| {
            let tool_name = args
                .get_or_undefined(0)
                .to_string(ctx)?
                .to_std_string_escaped();
            let raw_args = args.get_or_undefined(1);
            let args_json = js_value_to_json_string(raw_args, ctx)?;
            invoke_bridge(&call_state, &tool_name, args_json, ctx)
        })
    };
    context.register_global_builtin_callable(JsString::from("callTool"), 2, call_tool_fn)?;

    // tools.<name>(args)
    let mut tools_builder = ObjectInitializer::new(context);
    for name in available_tools {
        let tool_name = name.clone();
        let tool_state = Rc::clone(&state);
        let func = unsafe {
            NativeFunction::from_closure(move |_this, args, ctx| {
                let raw_args = args.get_or_undefined(0);
                let args_json = js_value_to_json_string(raw_args, ctx)?;
                invoke_bridge(&tool_state, &tool_name, args_json, ctx)
            })
        };
        tools_builder.function(func, JsString::from(name.as_str()), 1);
    }
    let tools_obj = tools_builder.build();
    context.register_global_property(JsString::from("tools"), tools_obj, Attribute::READONLY)?;

    Ok(())
}

fn invoke_bridge(
    state: &Rc<RefCell<BridgeState>>,
    tool_name: &str,
    args_json: String,
    ctx: &mut Context,
) -> JsResult<JsValue> {
    let output = state
        .borrow_mut()
        .call_tool(tool_name, args_json)
        .map_err(|msg| JsError::from_opaque(JsValue::from(JsString::from(msg))))?;

    if let Ok(parsed) = serde_json::from_str::<serde_json::Value>(&output) {
        if let Ok(js_val) = JsValue::from_json(&parsed, ctx) {
            return Ok(js_val);
        }
    }
    Ok(JsValue::from(JsString::from(output)))
}

fn js_value_to_json_string(val: &JsValue, ctx: &mut Context) -> JsResult<String> {
    if val.is_undefined() || val.is_null() {
        return Ok("{}".to_string());
    }
    if let Some(s) = val.as_string() {
        let raw = s.to_std_string_escaped();
        if raw.trim_start().starts_with('{') {
            return Ok(raw);
        }
    }
    let json = val.to_json(ctx)?;
    Ok(json.to_string())
}

fn format_result_value(val: &JsValue, ctx: &mut Context) -> String {
    if val.is_undefined() {
        return String::new();
    }
    if val.is_null() {
        return "null".to_string();
    }
    if let Some(s) = val.as_string() {
        return s.to_std_string_escaped();
    }
    if let Ok(json) = val.to_json(ctx) {
        return json.to_string();
    }
    val.to_string(ctx)
        .map(|s| s.to_std_string_escaped())
        .unwrap_or_default()
}

fn wrap_program(code: &str) -> String {
    let trimmed = code.trim();
    if trimmed.contains("return ") || trimmed.contains("return;") || trimmed.contains("return\n") {
        format!("(function() {{\n{trimmed}\n}})()")
    } else {
        trimmed.to_string()
    }
}
