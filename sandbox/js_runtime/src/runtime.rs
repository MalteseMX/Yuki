use std::borrow::Cow;
use std::cell::RefCell;
use std::collections::{HashMap, HashSet};
use std::fmt;
use std::os::raw::c_void;
use std::rc::Rc;
use std::sync::atomic::{AtomicBool, AtomicI32, Ordering};
use std::sync::{Arc, Mutex};
use std::time::{Duration, Instant};

use deno_core::{
    Extension, JsRuntime, OpDecl, OpState, PollEventLoopOptions, RuntimeOptions, op2, v8,
};
use deno_error::JsErrorBox;
use tokio::sync::{mpsc as tokio_mpsc, oneshot};

use crate::proto::{
    LogLine, ProgramFinished, RuntimeMessage, ToolCallRequest, ToolCallResponse, runtime_message,
};

pub const DEFAULT_MAX_HEAP_MB: usize = 64;
const HEAP_TERMINATE_HEADROOM_BYTES: usize = 8 * 1024 * 1024;

pub type PendingToolCalls = Arc<Mutex<HashMap<i32, oneshot::Sender<ToolCallResponse>>>>;

pub struct ProgramSpec {
    pub code: String,
    pub available_tools: Vec<String>,
    pub timeout_ms: u64,
    pub max_tool_calls: i32,
    pub max_heap_bytes: usize,
}

#[derive(Debug, Clone, PartialEq, Eq)]
pub enum RuntimeError {
    TokioInit(String),
    Bootstrap(String),
    HeapLimitExceeded,
    Cancelled(String),
    Timeout,
    JsException(String),
}

impl fmt::Display for RuntimeError {
    fn fmt(&self, f: &mut fmt::Formatter<'_>) -> fmt::Result {
        match self {
            Self::TokioInit(err) => write!(f, "Failed to initialize sandbox tokio runtime: {err}"),
            Self::Bootstrap(err) => {
                write!(f, "Failed to initialize Deno/V8 sandbox bindings: {err}")
            }
            Self::HeapLimitExceeded => write!(f, "PTC program exceeded V8 heap memory limit"),
            Self::Cancelled(reason) => write!(f, "{reason}"),
            Self::Timeout => write!(f, "PTC program execution exceeded wall-clock timeout"),
            Self::JsException(err) => write!(f, "{err}"),
        }
    }
}

/// Thread-safe termination coordinator shared between the gRPC task and the blocking V8 thread.
/// Eliminates the race where a host cancel/disconnect arrives before the V8 isolate handle is registered.
#[derive(Clone, Default)]
pub struct TerminationController {
    timed_out: Arc<AtomicBool>,
    cancelled: Arc<AtomicBool>,
    oom: Arc<AtomicBool>,
    cancel_reason: Arc<Mutex<Option<String>>>,
    isolate_handle: Arc<Mutex<Option<v8::IsolateHandle>>>,
}

impl TerminationController {
    /// Registers the V8 isolate handle. Returns `false` and immediately terminates the isolate
    /// if cancellation or timeout was already requested before V8 finished initializing.
    pub fn register_isolate(&self, handle: v8::IsolateHandle) -> bool {
        let mut slot = self
            .isolate_handle
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        if self.is_terminated() {
            handle.terminate_execution();
            return false;
        }
        *slot = Some(handle);
        true
    }

    pub fn clear_isolate(&self) {
        let mut slot = self
            .isolate_handle
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        *slot = None;
    }

    pub fn cancel(&self, reason: Option<String>) {
        if let Some(r) = reason {
            if !r.is_empty() {
                if let Ok(mut guard) = self.cancel_reason.lock() {
                    if guard.is_none() {
                        *guard = Some(r);
                    }
                }
            }
        }
        self.cancelled.store(true, Ordering::SeqCst);
        self.terminate_if_registered();
    }

    pub fn timeout(&self) {
        self.timed_out.store(true, Ordering::SeqCst);
        self.terminate_if_registered();
    }

    pub fn is_terminated(&self) -> bool {
        self.cancelled.load(Ordering::SeqCst)
            || self.timed_out.load(Ordering::SeqCst)
            || self.oom.load(Ordering::SeqCst)
    }

    pub fn classify_error(&self, fallback: impl fmt::Display) -> RuntimeError {
        if self.oom.load(Ordering::SeqCst) {
            return RuntimeError::HeapLimitExceeded;
        }
        if self.cancelled.load(Ordering::SeqCst) {
            let reason = self
                .cancel_reason
                .lock()
                .ok()
                .and_then(|g| g.clone())
                .unwrap_or_else(|| "Cancelled by host".to_string());
            return RuntimeError::Cancelled(reason);
        }
        if self.timed_out.load(Ordering::SeqCst) {
            return RuntimeError::Timeout;
        }
        RuntimeError::JsException(fallback.to_string())
    }

    fn terminate_if_registered(&self) {
        let slot = self
            .isolate_handle
            .lock()
            .unwrap_or_else(|e| e.into_inner());
        if let Some(handle) = slot.as_ref() {
            handle.terminate_execution();
        }
    }
}

struct BridgeState {
    allowed_tools: HashSet<String>,
    max_tool_calls: i32,
    call_count: Arc<AtomicI32>,
    deadline: Instant,
    out_tx: tokio_mpsc::Sender<Result<RuntimeMessage, tonic::Status>>,
    pending_calls: PendingToolCalls,
}

impl BridgeState {
    fn emit_log(&self, level: &str, message: String) {
        let msg = RuntimeMessage {
            payload: Some(runtime_message::Payload::LogLine(LogLine {
                level: level.to_string(),
                message,
            })),
        };
        let _ = self.out_tx.try_send(Ok(msg));
    }
}

#[op2(fast)]
fn op_yuki_log(state: &mut OpState, #[string] level: String, #[string] message: String) {
    if let Some(bridge) = state.try_borrow::<Arc<BridgeState>>() {
        bridge.emit_log(&level, message);
    }
}

#[op2]
#[string]
async fn op_yuki_call_tool(
    state: Rc<RefCell<OpState>>,
    #[string] tool_name: String,
    #[string] arguments_json: String,
) -> Result<String, JsErrorBox> {
    let bridge = {
        let borrowed = state.borrow();
        borrowed
            .try_borrow::<Arc<BridgeState>>()
            .cloned()
            .ok_or_else(|| JsErrorBox::generic("PTC bridge state unavailable"))?
    };

    // Fail closed: an empty allowed_tools set permits zero tool invocations.
    if !bridge.allowed_tools.contains(&tool_name) {
        return Err(JsErrorBox::generic(format!(
            "Tool '{tool_name}' is not available in this PTC sandbox"
        )));
    }

    let now = Instant::now();
    if now >= bridge.deadline {
        return Err(JsErrorBox::generic("PTC program execution timed out"));
    }

    let prev = bridge.call_count.fetch_add(1, Ordering::SeqCst);
    if prev >= bridge.max_tool_calls {
        bridge.call_count.fetch_sub(1, Ordering::SeqCst);
        return Err(JsErrorBox::generic(format!(
            "Exceeded maximum tool call budget ({}) in single PTC program",
            bridge.max_tool_calls
        )));
    }
    let call_index = prev + 1;

    let (tx, rx) = oneshot::channel::<ToolCallResponse>();
    {
        let mut pending = bridge
            .pending_calls
            .lock()
            .map_err(|_| JsErrorBox::generic("PTC pending call registry poisoned"))?;
        pending.insert(call_index, tx);
    }

    let req = RuntimeMessage {
        payload: Some(runtime_message::Payload::ToolRequest(ToolCallRequest {
            call_index,
            tool_name,
            arguments_json,
        })),
    };

    if bridge.out_tx.send(Ok(req)).await.is_err() {
        if let Ok(mut pending) = bridge.pending_calls.lock() {
            pending.remove(&call_index);
        }
        return Err(JsErrorBox::generic(
            "Host gRPC stream closed while awaiting tool call",
        ));
    }

    let remaining = bridge.deadline.saturating_duration_since(Instant::now());
    let resp = match tokio::time::timeout(remaining, rx).await {
        Ok(Ok(r)) => r,
        Ok(Err(_)) => {
            return Err(JsErrorBox::generic(
                "Tool call cancelled before host response",
            ));
        }
        Err(_) => {
            if let Ok(mut pending) = bridge.pending_calls.lock() {
                pending.remove(&call_index);
            }
            return Err(JsErrorBox::generic(
                "Timed out waiting for host tool response",
            ));
        }
    };

    if resp.call_index != call_index {
        return Err(JsErrorBox::generic(format!(
            "Protocol mismatch: expected response for call_index {call_index}, got {}",
            resp.call_index
        )));
    }
    if resp.is_error {
        return Err(JsErrorBox::generic(resp.output));
    }
    Ok(resp.output)
}

unsafe extern "C" fn near_heap_limit_callback(
    data: *mut c_void,
    current_heap_limit: usize,
    _initial_heap_limit: usize,
) -> usize {
    if !data.is_null() {
        // SAFETY: `GuardedJsRuntime` unregisters this callback in `Drop` before dropping
        // `js_runtime`, and declares `_heap_guard` after `js_runtime` so the `Box<HeapGuard>`
        // always outlives the V8 isolate even during panic unwind.
        let guard = unsafe { &*(data as *const HeapGuard) };
        guard.oom.store(true, Ordering::SeqCst);
        guard.isolate_handle.terminate_execution();
    }
    current_heap_limit.saturating_add(HEAP_TERMINATE_HEADROOM_BYTES)
}

struct HeapGuard {
    isolate_handle: v8::IsolateHandle,
    oom: Arc<AtomicBool>,
}

/// Owns a `JsRuntime` alongside its pinned `Box<HeapGuard>`.
/// Field declaration order guarantees `js_runtime` is dropped strictly BEFORE `_heap_guard`,
/// and `Drop` unregisters the V8 callback first so panic unwinding can never dereference freed memory.
struct GuardedJsRuntime {
    js_runtime: JsRuntime,
    max_heap_bytes: usize,
    controller: TerminationController,
    _heap_guard: Box<HeapGuard>,
}

impl GuardedJsRuntime {
    fn new(
        ext: Extension,
        max_heap_bytes: usize,
        bridge: Arc<BridgeState>,
        controller: TerminationController,
    ) -> Self {
        let create_params = v8::CreateParams::default().heap_limits(0, max_heap_bytes);
        let mut js_runtime = JsRuntime::new(RuntimeOptions {
            extensions: vec![ext],
            create_params: Some(create_params),
            ..Default::default()
        });
        js_runtime.op_state().borrow_mut().put(bridge);

        let isolate_handle = js_runtime.v8_isolate().thread_safe_handle();
        let heap_guard = Box::new(HeapGuard {
            isolate_handle,
            oom: Arc::clone(&controller.oom),
        });
        let guard_ptr: *mut c_void = (&*heap_guard as *const HeapGuard) as *mut c_void;
        js_runtime
            .v8_isolate()
            .add_near_heap_limit_callback(near_heap_limit_callback, guard_ptr);

        Self {
            js_runtime,
            max_heap_bytes,
            controller,
            _heap_guard: heap_guard,
        }
    }
}

impl Drop for GuardedJsRuntime {
    fn drop(&mut self) {
        self.controller.clear_isolate();
        self.js_runtime
            .v8_isolate()
            .remove_near_heap_limit_callback(near_heap_limit_callback, self.max_heap_bytes);
    }
}

/// Runs a single isolated Deno/V8 program on a dedicated current-thread Tokio runtime.
/// Registers the thread-safe `v8::IsolateHandle` with `TerminationController` so the gRPC
/// server can hard-terminate execution on wall-clock timeout, host cancellation, or disconnect.
pub fn execute_js_blocking(
    spec: ProgramSpec,
    out_tx: tokio_mpsc::Sender<Result<RuntimeMessage, tonic::Status>>,
    pending_calls: PendingToolCalls,
    controller: TerminationController,
) -> ProgramFinished {
    if controller.is_terminated() {
        return ProgramFinished {
            success: false,
            output: String::new(),
            error: controller
                .classify_error("Execution terminated before start")
                .to_string(),
            tool_calls_executed: 0,
        };
    }

    let timeout = Duration::from_millis(spec.timeout_ms.clamp(500, 60_000));
    let max_calls = spec.max_tool_calls.clamp(1, 50);
    let max_heap_bytes = spec
        .max_heap_bytes
        .clamp(16 * 1024 * 1024, 512 * 1024 * 1024);
    let allowed: HashSet<String> = spec.available_tools.iter().cloned().collect();
    let call_count = Arc::new(AtomicI32::new(0));

    let bridge = Arc::new(BridgeState {
        allowed_tools: allowed,
        max_tool_calls: max_calls,
        call_count: Arc::clone(&call_count),
        deadline: Instant::now() + timeout,
        out_tx,
        pending_calls,
    });

    let rt = match tokio::runtime::Builder::new_current_thread()
        .enable_time()
        .build()
    {
        Ok(rt) => rt,
        Err(err) => {
            return ProgramFinished {
                success: false,
                output: String::new(),
                error: RuntimeError::TokioInit(err.to_string()).to_string(),
                tool_calls_executed: 0,
            };
        }
    };

    let local = tokio::task::LocalSet::new();
    let result: Result<String, RuntimeError> = local.block_on(&rt, async move {
        const OPS: &[OpDecl] = &[op_yuki_log(), op_yuki_call_tool()];
        let ext = Extension {
            name: "yuki_ptc",
            ops: Cow::Borrowed(OPS),
            ..Default::default()
        };

        let mut guarded = GuardedJsRuntime::new(ext, max_heap_bytes, bridge, controller.clone());
        let isolate_handle = guarded.js_runtime.v8_isolate().thread_safe_handle();
        if !controller.register_isolate(isolate_handle) {
            return Err(controller.classify_error("Execution terminated before start"));
        }

        let bootstrap = build_bootstrap_script(&spec.available_tools);
        if let Err(err) = guarded
            .js_runtime
            .execute_script("<yuki:bootstrap>", bootstrap)
        {
            return Err(RuntimeError::Bootstrap(err.to_string()));
        }

        let program_script = wrap_async_program(&spec.code);
        let promise_global = guarded
            .js_runtime
            .execute_script("<yuki:program>", program_script)
            .map_err(|e| controller.classify_error(e))?;

        let resolve_fut = guarded.js_runtime.resolve(promise_global);
        guarded
            .js_runtime
            .run_event_loop(PollEventLoopOptions::default())
            .await
            .map_err(|e| controller.classify_error(e))?;

        let resolved = resolve_fut
            .await
            .map_err(|e| controller.classify_error(e))?;

        Ok(format_v8_value(&mut guarded.js_runtime, resolved))
    });

    let executed = call_count.load(Ordering::SeqCst);
    match result {
        Ok(output) => ProgramFinished {
            success: true,
            output,
            error: String::new(),
            tool_calls_executed: executed,
        },
        Err(err) => ProgramFinished {
            success: false,
            output: String::new(),
            error: err.to_string(),
            tool_calls_executed: executed,
        },
    }
}

fn format_v8_value(js_runtime: &mut JsRuntime, global: v8::Global<v8::Value>) -> String {
    deno_core::scope!(scope, js_runtime);
    let local = v8::Local::new(scope, global);
    if local.is_undefined() {
        return String::new();
    }
    if local.is_null() {
        return "null".to_string();
    }
    if local.is_string() {
        return local.to_rust_string_lossy(scope);
    }
    if let Some(json_str) = v8::json::stringify(scope, local) {
        return json_str.to_rust_string_lossy(scope);
    }
    local.to_rust_string_lossy(scope)
}

fn build_bootstrap_script(available_tools: &[String]) -> String {
    let tools_json = serde_json::to_string(available_tools).unwrap_or_else(|_| "[]".to_string());
    format!(
        r#"(function() {{
  const ops = globalThis.Deno.core.ops;
  const logOp = ops.op_yuki_log;
  const callToolOp = ops.op_yuki_call_tool;

  function formatArg(val) {{
    if (val === undefined) return "undefined";
    if (val === null) return "null";
    if (typeof val === "string") return val;
    try {{
      return JSON.stringify(val);
    }} catch (_e) {{
      return String(val);
    }}
  }}

  function serializeToolArgs(args) {{
    if (args === undefined || args === null) return "{{}}";
    if (typeof args === "string") {{
      const trimmed = args.trimStart();
      if (trimmed.startsWith("{{")) return args;
    }}
    return JSON.stringify(args);
  }}

  async function invokeTool(toolName, args) {{
    const argsJson = serializeToolArgs(args);
    const rawOutput = await callToolOp(String(toolName), argsJson);
    try {{
      return JSON.parse(rawOutput);
    }} catch (_e) {{
      return rawOutput;
    }}
  }}

  const consoleObj = Object.freeze({{
    log: (...args) => logOp("info", args.map(formatArg).join(" ")),
    info: (...args) => logOp("info", args.map(formatArg).join(" ")),
    warn: (...args) => logOp("warn", args.map(formatArg).join(" ")),
    error: (...args) => logOp("error", args.map(formatArg).join(" ")),
  }});

  Object.defineProperty(globalThis, "console", {{
    value: consoleObj,
    writable: false,
    enumerable: true,
    configurable: false,
  }});

  Object.defineProperty(globalThis, "callTool", {{
    value: invokeTool,
    writable: false,
    enumerable: true,
    configurable: false,
  }});

  const toolMap = Object.create(null);
  for (const name of {tools_json}) {{
    toolMap[name] = (args) => invokeTool(name, args);
  }}
  Object.defineProperty(globalThis, "tools", {{
    value: Object.freeze(toolMap),
    writable: false,
    enumerable: true,
    configurable: false,
  }});

  // Lock down internal Deno.core surface so user code cannot call raw runtime ops.
  try {{
    delete globalThis.Deno;
  }} catch (_e) {{
    globalThis.Deno = undefined;
  }}
}})();"#
    )
}

fn wrap_async_program(code: &str) -> String {
    let trimmed = code.trim();
    let looks_like_statement = trimmed.contains('\n')
        || trimmed.contains(';')
        || trimmed.starts_with("const ")
        || trimmed.starts_with("let ")
        || trimmed.starts_with("var ")
        || trimmed.starts_with("for ")
        || trimmed.starts_with("for(")
        || trimmed.starts_with("while ")
        || trimmed.starts_with("while(")
        || trimmed.starts_with("if ")
        || trimmed.starts_with("if(")
        || trimmed.starts_with("try ")
        || trimmed.starts_with("try{")
        || trimmed.starts_with("return ")
        || trimmed.starts_with("return;");

    if looks_like_statement {
        format!("(async function() {{\n{trimmed}\n}})()")
    } else {
        format!("(async function() {{\nreturn ({trimmed});\n}})()")
    }
}
