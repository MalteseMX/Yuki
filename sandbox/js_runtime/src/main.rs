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
use crate::server::JsRuntimeServer;

#[tokio::main]
async fn main() -> Result<(), Box<dyn std::error::Error>> {
    tracing_subscriber::fmt()
        .with_writer(std::io::stderr)
        .with_env_filter(
            tracing_subscriber::EnvFilter::try_from_default_env()
                .unwrap_or_else(|_| tracing_subscriber::EnvFilter::new("info")),
        )
        .init();

    let addr_str = std::env::args()
        .skip_while(|a| a != "--addr")
        .nth(1)
        .or_else(|| std::env::var("JS_RUNTIME_ADDR").ok())
        .unwrap_or_else(|| "127.0.0.1:50055".to_string());

    let addr: SocketAddr = addr_str.parse()?;
    let listener = TcpListener::bind(addr).await?;
    let local_addr = listener.local_addr()?;

    // Emit machine-readable readiness line for parent harness / sidecar healthchecks.
    println!("LISTENING {local_addr}");
    let _ = std::io::stdout().flush();

    Server::builder()
        .add_service(JsRuntimeServiceServer::new(JsRuntimeServer))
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
    use crate::proto::{HostMessage, StartProgram, ToolCallResponse, host_message, runtime_message};
    use tokio_stream::StreamExt;
    use tokio_stream::wrappers::ReceiverStream;

    #[tokio::test]
    async fn bidirectional_streaming_executes_js_and_tool_callbacks_and_blocks_infinite_loops() {
        let listener = TcpListener::bind("127.0.0.1:0").await.unwrap();
        let addr = listener.local_addr().unwrap();

        let server_task = tokio::spawn(async move {
            Server::builder()
                .add_service(JsRuntimeServiceServer::new(JsRuntimeServer))
                .serve_with_incoming(TcpListenerStream::new(listener))
                .await
                .unwrap();
        });

        let endpoint = format!("http://{addr}");
        let mut client = JsRuntimeServiceClient::connect(endpoint).await.unwrap();

        // 1. Happy path: JS calls two tools and aggregates their JSON responses.
        let (tx, rx) = tokio::sync::mpsc::channel(16);
        tx.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-1".into(),
                parent_tool_call_id: "call-1".into(),
                code: r#"
                    console.log("starting ptc");
                    const a = tools.fetch_price({ symbol: "BTC" });
                    const b = tools.fetch_price({ symbol: "ETH" });
                    return { total: a.price + b.price, count: 2 };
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
        let mut finished = None;
        while let Some(msg) = stream.next().await {
            let msg = msg.unwrap();
            match msg.payload {
                Some(runtime_message::Payload::LogLine(l)) => logs.push(l.message),
                Some(runtime_message::Payload::ToolRequest(req)) => {
                    assert_eq!(req.tool_name, "fetch_price");
                    let price = if req.arguments_json.contains("BTC") { 100 } else { 50 };
                    tx.send(HostMessage {
                        payload: Some(host_message::Payload::ToolResponse(ToolCallResponse {
                            call_index: req.call_index,
                            output: format!(r#"{{"price":{price}}}"#),
                            is_error: false,
                        })),
                    })
                    .await
                    .unwrap();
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
        assert!(logs.iter().any(|l| l.contains("starting ptc")));

        // 2. Safety limit: infinite loop is terminated by Boa runtime loop limit.
        let (tx2, rx2) = tokio::sync::mpsc::channel(4);
        tx2.send(HostMessage {
            payload: Some(host_message::Payload::Start(StartProgram {
                run_id: "run-2".into(),
                parent_tool_call_id: "call-2".into(),
                code: "while (true) {}".into(),
                available_tools: vec![],
                timeout_ms: 5_000,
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
        let fin2 = loop {
            let msg = stream2.next().await.unwrap().unwrap();
            if let Some(runtime_message::Payload::Finished(f)) = msg.payload {
                break f;
            }
        };
        assert!(!fin2.success);
        assert!(!fin2.error.is_empty());

        server_task.abort();
    }
}
