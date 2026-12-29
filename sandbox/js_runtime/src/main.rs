pub mod proto {
    tonic::include_proto!("yuki.ptc.v1");
}

pub mod runtime;
pub mod server;

use std::io::Write;
use std::net::SocketAddr;

use tokio::net::TcpListener;
use tokio_stream::wrappers::TcpListenerStream;
use tonic::transport::Server;

use crate::proto::js_runtime_service_server::JsRuntimeServiceServer;
use crate::runtime::DEFAULT_MAX_HEAP_MB;
use crate::server::{DEFAULT_MAX_CONCURRENCY, JsRuntimeServer};

fn parse_listen_addr() -> String {
    let args: Vec<String> = std::env::args().collect();
    for flag in ["--addr", "--listen"] {
        if let Some(pos) = args.iter().position(|a| a == flag) {
            if let Some(val) = args.get(pos + 1) {
                return val.clone();
            }
        }
    }
    std::env::var("YUKI_JS_RUNTIME_ADDR").unwrap_or_else(|_| "127.0.0.1:50055".to_string())
}

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    tracing_subscriber::fmt()
        .with_writer(std::io::stderr)
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info")),
        )
        .init();

    let addr_str = parse_listen_addr();
    let max_concurrency = std::env::var("YUKI_JS_RUNTIME_MAX_CONCURRENCY")
        .ok()
        .and_then(|v| v.parse::<usize>().ok())
        .unwrap_or(DEFAULT_MAX_CONCURRENCY);
    let max_heap_mb = std::env::var("YUKI_JS_RUNTIME_MAX_HEAP_MB")
        .ok()
        .and_then(|v| v.parse::<usize>().ok())
        .unwrap_or(DEFAULT_MAX_HEAP_MB);

    let addr: SocketAddr = addr_str.parse()?;
    let listener = TcpListener::bind(addr).await?;
    let local_addr = listener.local_addr()?;

    // Emit machine-readable readiness line for parent harness / sidecar healthchecks.
    println!("LISTENING {local_addr}");
    let _ = std::io::stdout().flush();

    let service = JsRuntimeServer::new(max_concurrency, max_heap_mb * 1024 * 1024);

    Server::builder()
        .add_service(JsRuntimeServiceServer::new(service))
        .serve_with_incoming_shutdown(TcpListenerStream::new(listener), async {
            let _ = tokio::signal::ctrl_c().await;
        })
        .await?;

    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::proto::js_runtime_service_client::JsRuntimeServiceClient;
    use crate::proto::{
        CancelProgram, HostMessage, StartProgram, ToolCallResponse, host_message, runtime_message,
    };
    use tokio_stream::StreamExt;
    use tokio_stream::wrappers::ReceiverStream;

    async fn start_test_server() -> (String, tokio::task::JoinHandle<()>) {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server_task = tokio::spawn(async move {
            Server::builder()
                .add_service(JsRuntimeServiceServer::new(JsRuntimeServer::default()))
                .serve_with_incoming(TcpListenerStream::new(listener))
                .await
                .unwrap();
        });
        (format!("http://{addr}"), server_task)
    }

    #[tokio::test]
    async fn deno_v8_executes_async_and_parallel_promise_all_tool_callbacks_and_locks_sandbox() {
        let (endpoint, server_task) = start_test_server().await;
        let mut client = JsRuntimeServiceClient::connect(endpoint).await.unwrap();

        // 1. Parallel Promise.all tool calls + out-of-order responses + sandbox isolation checks.
        let (tx, rx) = tokio::sync::mpsc::channel(16);
        tx.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-1".into(),
                parent_tool_call_id: "call-1".into(),
                code: r#"
                    console.log("starting deno v8 ptc");
                    if (typeof Deno !== "undefined") throw new Error("Deno leaked");
                    if (typeof fetch !== "undefined") throw new Error("fetch leaked");
                    const [a, b] = await Promise.all([
                        tools.fetch_price({ symbol: "BTC" }),
                        tools.fetch_price({ symbol: "ETH" }),
                    ]);
                    return { total: a.price + b.price, btc: a.price, eth: b.price };
                "#
                .into(),
                available_tools: vec!["fetch_price".into()],
                timeout_ms: 5_000,
                max_tool_calls: 5,
            })),
        })
        .await
        .unwrap();

        let mut stream = client
            .execute_program(ReceiverStream::new(rx))
            .await
            .unwrap()
            .into_inner();

        let mut logs = Vec::new();
        let mut buffered_requests = Vec::new();
        let mut finished = None;

        while let Some(msg) = stream.next().await {
            let msg = msg.unwrap();
            match msg.payload {
                Some(runtime_message::Payload::LogLine(l)) => logs.push(l.message),
                Some(runtime_message::Payload::ToolRequest(req)) => {
                    assert_eq!(req.tool_name, "fetch_price");
                    buffered_requests.push(req);
                    // Wait until BOTH concurrent Promise.all requests arrive, then reply out-of-order!
                    if buffered_requests.len() == 2 {
                        for r in buffered_requests.drain(..).rev() {
                            let price = if r.arguments_json.contains("BTC") {
                                100
                            } else {
                                50
                            };
                            tx.send(HostMessage {
                                payload: Some(host_message::Payload::ToolResponse(
                                    ToolCallResponse {
                                        call_index: r.call_index,
                                        output: format!(r#"{{"price":{price}}}"#),
                                        is_error: false,
                                    },
                                )),
                            })
                            .await
                            .unwrap();
                        }
                    }
                }
                Some(runtime_message::Payload::Finished(f)) => {
                    finished = Some(f);
                    break;
                }
                None => {}
            }
        }
        let fin = finished.expect("finished message");
        assert!(fin.success, "error: {}", fin.error);
        assert_eq!(fin.tool_calls_executed, 2);
        assert!(fin.output.contains("\"total\":150"));
        assert!(fin.output.contains("\"btc\":100"));
        assert!(fin.output.contains("\"eth\":50"));
        assert!(logs.iter().any(|l| l.contains("starting deno v8 ptc")));

        server_task.abort();
    }

    #[tokio::test]
    async fn deno_v8_hard_terminates_infinite_loop_oom_and_host_cancel() {
        let (endpoint, server_task) = start_test_server().await;
        let mut client = JsRuntimeServiceClient::connect(endpoint).await.unwrap();

        // 1. Infinite loop hard-terminated by V8 IsolateHandle::terminate_execution() on timeout.
        let (tx1, rx1) = tokio::sync::mpsc::channel(4);
        tx1.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-loop".into(),
                parent_tool_call_id: "call-loop".into(),
                code: "while (true) {}".into(),
                available_tools: vec![],
                timeout_ms: 600,
                max_tool_calls: 5,
            })),
        })
        .await
        .unwrap();
        let mut stream1 = client
            .execute_program(ReceiverStream::new(rx1))
            .await
            .unwrap()
            .into_inner();
        let fin1 = loop {
            let msg = stream1.next().await.unwrap().unwrap();
            if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                break f;
            }
        };
        assert!(!fin1.success);
        assert!(
            fin1.error.contains("timeout"),
            "unexpected error: {}",
            fin1.error
        );

        // 2. Host CancelProgram hard-terminates a spinning script immediately.
        let (tx2, rx2) = tokio::sync::mpsc::channel(4);
        tx2.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-cancel".into(),
                parent_tool_call_id: "call-cancel".into(),
                code: "while (true) {}".into(),
                available_tools: vec![],
                timeout_ms: 10_000,
                max_tool_calls: 5,
            })),
        })
        .await
        .unwrap();
        let mut stream2 = client
            .execute_program(ReceiverStream::new(rx2))
            .await
            .unwrap()
            .into_inner();
        tokio::time::sleep(std::time::Duration::from_millis(120)).await;
        tx2.send(HostMessage {
            payload: Some(host_message::Payload::Cancel(CancelProgram {
                reason: "user cancelled".into(),
            })),
        })
        .await
        .unwrap();
        let fin2 = loop {
            let msg = stream2.next().await.unwrap().unwrap();
            if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                break f;
            }
        };
        assert!(!fin2.success);
        assert!(
            fin2.error.contains("user cancelled"),
            "unexpected error: {}",
            fin2.error
        );

        // 3. Memory bomb hits V8 near-heap-limit callback and terminates cleanly without crashing server.
        let (tx3, rx3) = tokio::sync::mpsc::channel(4);
        tx3.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-oom".into(),
                parent_tool_call_id: "call-oom".into(),
                code: r#"
                    const chunks = [];
                    while (true) {
                        chunks.push("A".repeat(1024 * 1024));
                    }
                "#
                .into(),
                available_tools: vec![],
                timeout_ms: 10_000,
                max_tool_calls: 5,
            })),
        })
        .await
        .unwrap();
        let mut stream3 = client
            .execute_program(ReceiverStream::new(rx3))
            .await
            .unwrap()
            .into_inner();
        let fin3 = loop {
            let msg = stream3.next().await.unwrap().unwrap();
            if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                break f;
            }
        };
        assert!(!fin3.success);
        assert!(
            fin3.error.contains("heap memory limit") || fin3.error.contains("timeout"),
            "unexpected oom error: {}",
            fin3.error
        );

        // 4. Server stays healthy after OOM & timeout & cancel.
        let (tx4, rx4) = tokio::sync::mpsc::channel(4);
        tx4.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-ok".into(),
                parent_tool_call_id: "call-ok".into(),
                code: "21 * 2".into(),
                available_tools: vec![],
                timeout_ms: 5_000,
                max_tool_calls: 5,
            })),
        })
        .await
        .unwrap();
        let mut stream4 = client
            .execute_program(ReceiverStream::new(rx4))
            .await
            .unwrap()
            .into_inner();
        let fin4 = loop {
            let msg = stream4.next().await.unwrap().unwrap();
            if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                break f;
            }
        };
        assert!(fin4.success, "error: {}", fin4.error);
        assert_eq!(fin4.output, "42");

        server_task.abort();
    }

    #[tokio::test]
    async fn empty_allowed_tools_fails_closed_and_early_disconnect_reclaims_worker() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();
        let server_task = tokio::spawn(async move {
            // Single concurrency slot proves a disconnected spinning script cannot wedge the server.
            Server::builder()
                .add_service(JsRuntimeServiceServer::new(JsRuntimeServer::new(
                    1,
                    DEFAULT_MAX_HEAP_MB * 1024 * 1024,
                )))
                .serve_with_incoming(TcpListenerStream::new(listener))
                .await
                .unwrap();
        });
        let mut client = JsRuntimeServiceClient::connect(format!("http://{addr}"))
            .await
            .unwrap();

        // 1. Empty available_tools must deny callTool() rather than failing open.
        let (tx_deny, rx_deny) = tokio::sync::mpsc::channel(4);
        tx_deny
            .send(HostMessage {
                payload: Some(host_message::Payload::Start(StartProgram {
                    run_id: "run-deny".into(),
                    parent_tool_call_id: "call-deny".into(),
                    code: r#"return await callTool("forbidden_tool", {});"#.into(),
                    available_tools: vec![],
                    timeout_ms: 5_000,
                    max_tool_calls: 5,
                })),
            })
            .await
            .unwrap();
        let mut deny_stream = client
            .execute_program(ReceiverStream::new(rx_deny))
            .await
            .unwrap()
            .into_inner();
        let deny_fin = loop {
            let msg = deny_stream.next().await.unwrap().unwrap();
            if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                break f;
            }
        };
        assert!(!deny_fin.success);
        assert!(
            deny_fin.error.contains("not available"),
            "expected fail-closed tool error, got: {}",
            deny_fin.error
        );

        // 2. Start an infinite loop and immediately drop the client stream (early disconnect).
        {
            let (tx_drop, rx_drop) = tokio::sync::mpsc::channel(4);
            tx_drop
                .send(HostMessage {
                    payload: Some(host_message::Payload::Start(StartProgram {
                        run_id: "run-disconnect".into(),
                        parent_tool_call_id: "call-disconnect".into(),
                        code: "while (true) {}".into(),
                        available_tools: vec![],
                        timeout_ms: 30_000,
                        max_tool_calls: 5,
                    })),
                })
                .await
                .unwrap();
            let _drop_stream = client
                .execute_program(ReceiverStream::new(rx_drop))
                .await
                .unwrap()
                .into_inner();
            // Dropping tx_drop immediately closes the inbound stream before or during V8 startup.
        }

        // 3. With concurrency = 1, a subsequent program must complete quickly (not stuck for 30s).
        let (tx_ok, rx_ok) = tokio::sync::mpsc::channel(4);
        tx_ok
            .send(HostMessage {
                payload: Some(host_message::Payload::Start(StartProgram {
                    run_id: "run-after-drop".into(),
                    parent_tool_call_id: "call-after-drop".into(),
                    code: "6 * 7".into(),
                    available_tools: vec![],
                    timeout_ms: 5_000,
                    max_tool_calls: 5,
                })),
            })
            .await
            .unwrap();
        let mut ok_stream = client
            .execute_program(ReceiverStream::new(rx_ok))
            .await
            .unwrap()
            .into_inner();
        let ok_fin = tokio::time::timeout(std::time::Duration::from_secs(4), async {
            loop {
                let msg = ok_stream.next().await.unwrap().unwrap();
                if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                    break f;
                }
            }
        })
        .await
        .expect("server remained wedged after early disconnect");
        assert!(ok_fin.success, "error: {}", ok_fin.error);
        assert_eq!(ok_fin.output, "42");

        server_task.abort();
    }
}
