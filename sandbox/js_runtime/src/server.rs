use std::collections::HashMap;
use std::pin::Pin;
use std::sync::atomic::Ordering;
use std::sync::{Arc, Mutex};
use std::time::Duration;

use deno_core::v8;
use tokio::sync::{Semaphore, mpsc as tokio_mpsc, oneshot};
use tokio_stream::wrappers::ReceiverStream;
use tokio_stream::{Stream, StreamExt};
use tonic::{Request, Response, Status, Streaming};

use crate::proto::js_runtime_service_server::JsRuntimeService;
use crate::proto::{HostMessage, ProgramFinished, RuntimeMessage, host_message, runtime_message};
use crate::runtime::{
    DEFAULT_MAX_HEAP_MB, PendingToolCalls, ProgramSpec, TerminationFlags, execute_js_blocking,
};

pub const DEFAULT_MAX_CONCURRENCY: usize = 16;

#[derive(Debug, Clone)]
pub struct JsRuntimeServer {
    concurrency_limit: Arc<Semaphore>,
    max_heap_bytes: usize,
}

impl Default for JsRuntimeServer {
    fn default() -> Self {
        Self::new(DEFAULT_MAX_CONCURRENCY, DEFAULT_MAX_HEAP_MB * 1024 * 1024)
    }
}

impl JsRuntimeServer {
    pub fn new(max_concurrency: usize, max_heap_bytes: usize) -> Self {
        Self {
            concurrency_limit: Arc::new(Semaphore::new(max_concurrency.max(1))),
            max_heap_bytes: max_heap_bytes.clamp(16 * 1024 * 1024, 512 * 1024 * 1024),
        }
    }
}

#[tonic::async_trait]
impl JsRuntimeService for JsRuntimeServer {
    type ExecuteProgramStream =
        Pin<Box<dyn Stream<Item = Result<RuntimeMessage, Status>> + Send + 'static>>;

    async fn execute_program(
        &self,
        request: Request<Streaming<HostMessage>>,
    ) -> Result<Response<Self::ExecuteProgramStream>, Status> {
        let traceparent = request
            .metadata()
            .get("traceparent")
            .and_then(|v| v.to_str().ok())
            .map(str::to_owned);
        let mut inbound = request.into_inner();
        let (out_tx, out_rx) = tokio_mpsc::channel::<Result<RuntimeMessage, Status>>(64);
        let semaphore = Arc::clone(&self.concurrency_limit);
        let max_heap_bytes = self.max_heap_bytes;

        tokio::spawn(async move {
            let _permit = match semaphore.acquire_owned().await {
                Ok(permit) => permit,
                Err(_) => {
                    let _ = out_tx
                        .send(Ok(finished_msg(
                            false,
                            "",
                            "Sandbox runtime is shutting down",
                            0,
                        )))
                        .await;
                    return;
                }
            };

            let first = match inbound.next().await {
                Some(Ok(msg)) => msg,
                Some(Err(status)) => {
                    let _ = out_tx.send(Err(status)).await;
                    return;
                }
                None => {
                    let _ = out_tx
                        .send(Ok(finished_msg(
                            false,
                            "",
                            "Empty host stream before StartProgram",
                            0,
                        )))
                        .await;
                    return;
                }
            };

            let start = match first.payload {
                Some(host_message::Payload::Start(s)) => s,
                _ => {
                    let _ = out_tx
                        .send(Ok(finished_msg(
                            false,
                            "",
                            "First HostMessage must be StartProgram",
                            0,
                        )))
                        .await;
                    return;
                }
            };

            if let Some(ref tp) = traceparent {
                tracing::info!(
                    traceparent = %tp,
                    run_id = %start.run_id,
                    parent_tool_call_id = %start.parent_tool_call_id,
                    "executing Deno/V8 PTC program with propagated trace context"
                );
            }

            let timeout_ms = if start.timeout_ms <= 0 {
                15_000u64
            } else {
                (start.timeout_ms as u64).clamp(500, 60_000)
            };

            let spec = ProgramSpec {
                code: start.code,
                available_tools: start.available_tools,
                timeout_ms,
                max_tool_calls: if start.max_tool_calls <= 0 {
                    20
                } else {
                    start.max_tool_calls
                },
                max_heap_bytes,
            };

            let pending_calls: PendingToolCalls = Arc::new(Mutex::new(HashMap::new()));
            let worker_pending = Arc::clone(&pending_calls);
            let worker_out_tx = out_tx.clone();
            let (handle_tx, mut handle_rx) = oneshot::channel::<v8::IsolateHandle>();
            let flags = TerminationFlags::default();
            let worker_flags = flags.clone();

            let mut js_handle = tokio::task::spawn_blocking(move || {
                execute_js_blocking(spec, worker_out_tx, worker_pending, handle_tx, worker_flags)
            });

            let mut isolate_handle: Option<v8::IsolateHandle> = None;
            let timeout_sleep = tokio::time::sleep(Duration::from_millis(timeout_ms));
            tokio::pin!(timeout_sleep);

            loop {
                tokio::select! {
                    Ok(h) = &mut handle_rx, if isolate_handle.is_none() => {
                        isolate_handle = Some(h);
                    }
                    res = &mut js_handle => {
                        let finished = match res {
                            Ok(f) => f,
                            Err(join_err) => ProgramFinished {
                                success: false,
                                output: String::new(),
                                error: format!("Deno/V8 sandbox worker panicked: {join_err}"),
                                tool_calls_executed: 0,
                            },
                        };
                        let _ = out_tx.send(Ok(RuntimeMessage {
                            payload: Some(runtime_message::Payload::Finished(finished)),
                        })).await;
                        break;
                    }
                    maybe_msg = inbound.next() => {
                        match maybe_msg {
                            Some(Ok(host_msg)) => {
                                match host_msg.payload {
                                    Some(host_message::Payload::ToolResponse(tr)) => {
                                        let sender = pending_calls
                                            .lock()
                                            .ok()
                                            .and_then(|mut map| map.remove(&tr.call_index));
                                        if let Some(tx) = sender {
                                            let _ = tx.send(tr);
                                        }
                                    }
                                    Some(host_message::Payload::Cancel(c)) => {
                                        let reason = if c.reason.is_empty() {
                                            "Cancelled by host".to_string()
                                        } else {
                                            c.reason
                                        };
                                        flags.cancelled.store(true, Ordering::SeqCst);
                                        if let Ok(mut guard) = flags.cancel_reason.lock() {
                                            *guard = Some(reason.clone());
                                        }
                                        cancel_pending(&pending_calls);
                                        terminate_isolate(&mut isolate_handle, &mut handle_rx);
                                        let finished = await_worker_or_fallback(
                                            &mut js_handle,
                                            &reason,
                                        ).await;
                                        let _ = out_tx.send(Ok(RuntimeMessage {
                                            payload: Some(runtime_message::Payload::Finished(finished)),
                                        })).await;
                                        break;
                                    }
                                    _ => {}
                                }
                            }
                            Some(Err(_)) | None => {
                                flags.cancelled.store(true, Ordering::SeqCst);
                                cancel_pending(&pending_calls);
                                terminate_isolate(&mut isolate_handle, &mut handle_rx);
                                break;
                            }
                        }
                    }
                    _ = &mut timeout_sleep => {
                        flags.timed_out.store(true, Ordering::SeqCst);
                        cancel_pending(&pending_calls);
                        terminate_isolate(&mut isolate_handle, &mut handle_rx);
                        let finished = await_worker_or_fallback(
                            &mut js_handle,
                            "PTC program execution exceeded wall-clock timeout",
                        ).await;
                        let _ = out_tx.send(Ok(RuntimeMessage {
                            payload: Some(runtime_message::Payload::Finished(finished)),
                        })).await;
                        break;
                    }
                }
            }
        });

        Ok(Response::new(Box::pin(ReceiverStream::new(out_rx))))
    }
}

fn cancel_pending(pending: &PendingToolCalls) {
    if let Ok(mut map) = pending.lock() {
        map.clear();
    }
}

fn terminate_isolate(
    isolate_handle: &mut Option<v8::IsolateHandle>,
    handle_rx: &mut oneshot::Receiver<v8::IsolateHandle>,
) {
    if isolate_handle.is_none() {
        if let Ok(h) = handle_rx.try_recv() {
            *isolate_handle = Some(h);
        }
    }
    if let Some(handle) = isolate_handle.as_ref() {
        handle.terminate_execution();
    }
}

async fn await_worker_or_fallback(
    js_handle: &mut tokio::task::JoinHandle<ProgramFinished>,
    fallback_error: &str,
) -> ProgramFinished {
    match tokio::time::timeout(Duration::from_secs(2), js_handle).await {
        Ok(Ok(f)) => f,
        Ok(Err(join_err)) => ProgramFinished {
            success: false,
            output: String::new(),
            error: format!("Deno/V8 sandbox worker panicked: {join_err}"),
            tool_calls_executed: 0,
        },
        Err(_) => ProgramFinished {
            success: false,
            output: String::new(),
            error: fallback_error.to_string(),
            tool_calls_executed: 0,
        },
    }
}

fn finished_msg(success: bool, output: &str, error: &str, calls: i32) -> RuntimeMessage {
    RuntimeMessage {
        payload: Some(runtime_message::Payload::Finished(ProgramFinished {
            success,
            output: output.to_string(),
            error: error.to_string(),
            tool_calls_executed: calls,
        })),
    }
}
