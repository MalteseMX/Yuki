use std::pin::Pin;
use std::sync::mpsc;
use std::time::Duration;

use tokio::sync::mpsc as tokio_mpsc;
use tokio_stream::wrappers::ReceiverStream;
use tokio_stream::{Stream, StreamExt};
use tonic::{Request, Response, Status, Streaming};

use crate::proto::js_runtime_service_server::JsRuntimeService;
use crate::proto::{HostMessage, ProgramFinished, RuntimeMessage, host_message, runtime_message};
use crate::runtime::{ProgramSpec, execute_js_blocking};

#[derive(Debug, Default)]
pub struct JsRuntimeServer;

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

        tokio::spawn(async move {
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
                    "executing PTC program with propagated trace context"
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
            };

            let (resp_tx, resp_rx) = mpsc::channel();
            let worker_out_tx = out_tx.clone();
            let mut js_handle = tokio::task::spawn_blocking(move || {
                execute_js_blocking(spec, worker_out_tx, resp_rx)
            });

            let timeout_sleep = tokio::time::sleep(Duration::from_millis(timeout_ms + 250));
            tokio::pin!(timeout_sleep);

            loop {
                tokio::select! {
                    res = &mut js_handle => {
                        let finished = match res {
                            Ok(f) => f,
                            Err(join_err) => ProgramFinished {
                                success: false,
                                output: String::new(),
                                error: format!("Sandbox worker panicked: {join_err}"),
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
                                        let _ = resp_tx.send(tr);
                                    }
                                    Some(host_message::Payload::Cancel(c)) => {
                                        drop(resp_tx);
                                        let reason = if c.reason.is_empty() {
                                            "Cancelled by host".to_string()
                                        } else {
                                            c.reason
                                        };
                                        let _ = out_tx.send(Ok(finished_msg(false, "", &reason, 0))).await;
                                        break;
                                    }
                                    _ => {}
                                }
                            }
                            Some(Err(_)) | None => {
                                drop(resp_tx);
                                break;
                            }
                        }
                    }
                    _ = &mut timeout_sleep => {
                        drop(resp_tx);
                        let _ = out_tx.send(Ok(finished_msg(
                            false,
                            "",
                            "PTC program execution exceeded wall-clock timeout",
                            0,
                        ))).await;
                        break;
                    }
                }
            }
        });

        Ok(Response::new(Box::pin(ReceiverStream::new(out_rx))))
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
