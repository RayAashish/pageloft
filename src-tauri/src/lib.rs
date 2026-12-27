use serde::Serialize;
use std::collections::HashMap;
use std::io::{Read, Write};
use std::net::TcpListener;
use std::sync::Mutex;
use std::time::{Duration, Instant};

struct OAuthLoopbackState(Mutex<Option<TcpListener>>);

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct DesktopPlatformInfo {
    os: &'static str,
    arch: &'static str,
    version: &'static str,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct OAuthLoopbackStart {
    port: u16,
    redirect_uri: String,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct OAuthCallbackPayload {
    code: String,
    state: String,
}

fn percent_decode(input: &str) -> String {
    let bytes = input.as_bytes();
    let mut out = Vec::with_capacity(bytes.len());
    let mut i = 0;
    while i < bytes.len() {
        if bytes[i] == b'%' && i + 2 < bytes.len() {
            if let Ok(hex) = std::str::from_utf8(&bytes[i + 1..i + 3]) {
                if let Ok(val) = u8::from_str_radix(hex, 16) {
                    out.push(val);
                    i += 3;
                    continue;
                }
            }
        } else if bytes[i] == b'+' {
            out.push(b' ');
            i += 1;
            continue;
        }
        out.push(bytes[i]);
        i += 1;
    }
    String::from_utf8_lossy(&out).to_string()
}

fn parse_query_params(query: &str) -> HashMap<String, String> {
    let mut map = HashMap::new();
    for pair in query.split('&') {
        if pair.is_empty() {
            continue;
        }
        if let Some((k, v)) = pair.split_once('=') {
            map.insert(percent_decode(k), percent_decode(v));
        }
    }
    map
}

fn write_http_response(mut stream: std::net::TcpStream, status: &str, content_type: &str, body: &str) {
    let resp = format!(
        "HTTP/1.1 {status}\r\nContent-Type: {content_type}\r\nContent-Length: {}\r\nConnection: close\r\nCache-Control: no-store\r\n\r\n{body}",
        body.len()
    );
    let _ = stream.write_all(resp.as_bytes());
    let _ = stream.flush();
}

#[tauri::command]
fn get_desktop_platform_info() -> DesktopPlatformInfo {
    DesktopPlatformInfo {
        os: std::env::consts::OS,
        arch: std::env::consts::ARCH,
        version: env!("CARGO_PKG_VERSION"),
    }
}

#[tauri::command]
fn begin_desktop_oauth_loopback(
    state: tauri::State<'_, OAuthLoopbackState>,
) -> Result<OAuthLoopbackStart, String> {
    let listener = TcpListener::bind("127.0.0.1:0")
        .map_err(|e| format!("Failed to bind local OAuth callback port: {e}"))?;
    let port = listener
        .local_addr()
        .map_err(|e| format!("Failed to read OAuth callback port: {e}"))?
        .port();
    listener
        .set_nonblocking(true)
        .map_err(|e| format!("Failed to configure OAuth callback socket: {e}"))?;

    let mut guard = state
        .0
        .lock()
        .map_err(|_| "OAuth loopback state lock poisoned".to_string())?;
    *guard = Some(listener);

    Ok(OAuthLoopbackStart {
        port,
        redirect_uri: format!("http://127.0.0.1:{port}/oauth/callback"),
    })
}

#[tauri::command]
async fn wait_desktop_oauth_callback(
    expected_state: String,
    state: tauri::State<'_, OAuthLoopbackState>,
) -> Result<OAuthCallbackPayload, String> {
    let listener = {
        let mut guard = state
            .0
            .lock()
            .map_err(|_| "OAuth loopback state lock poisoned".to_string())?;
        guard
            .take()
            .ok_or_else(|| "OAuth loopback listener was not initialized.".to_string())?
    };

    tauri::async_runtime::spawn_blocking(move || -> Result<OAuthCallbackPayload, String> {
        let deadline = Instant::now() + Duration::from_secs(180);
        let success_html = r#"<!doctype html><html><head><meta charset="utf-8"><title>PageLoft Connected</title></head><body style="font-family:-apple-system,BlinkMacSystemFont,'Segoe UI',sans-serif;background:#f8fafc;color:#0f172a;display:flex;align-items:center;justify-content:center;height:100vh;margin:0;"><div style="background:#fff;border:1px solid #e2e8f0;border-radius:16px;padding:32px 36px;max-width:420px;text-align:center;box-shadow:0 12px 32px rgba(15,23,42,.08);"><div style="font-size:34px;margin-bottom:10px;">&#x2705;</div><h2 style="margin:0 0 8px;">Connected to PageLoft</h2><p style="margin:0;color:#475569;font-size:14px;line-height:1.5;">Google Drive &amp; Inkflow sync is authorized. You can close this browser tab and return to PageLoft Desktop.</p></div></body></html>"#;

        loop {
            if Instant::now() >= deadline {
                return Err("Google Sign-In timed out. Please try again.".to_string());
            }

            match listener.accept() {
                Ok((mut stream, _)) => {
                    let _ = stream.set_read_timeout(Some(Duration::from_secs(5)));
                    let _ = stream.set_nonblocking(false);
                    let mut buf = [0u8; 4096];
                    let n = match stream.read(&mut buf) {
                        Ok(n) if n > 0 => n,
                        _ => continue,
                    };
                    let req_text = String::from_utf8_lossy(&buf[..n]);
                    let first_line = req_text.lines().next().unwrap_or("");
                    let target = first_line.split_whitespace().nth(1).unwrap_or("");

                    if !target.starts_with("/oauth/callback") {
                        write_http_response(stream, "204 No Content", "text/plain; charset=utf-8", "");
                        continue;
                    }

                    let query = target.split_once('?').map(|(_, q)| q).unwrap_or("");
                    let params = parse_query_params(query);

                    if let Some(err_code) = params.get("error") {
                        let err_html = format!(
                            r#"<!doctype html><html><body style="font-family:-apple-system,sans-serif;padding:40px;text-align:center;"><h2>Sign-In Cancelled</h2><p>Google returned: {}</p></body></html>"#,
                            err_code.replace('<', "&lt;").replace('>', "&gt;")
                        );
                        write_http_response(stream, "400 Bad Request", "text/html; charset=utf-8", &err_html);
                        return Err(format!("Google Sign-In returned error: {err_code}"));
                    }

                    let returned_state = params.get("state").cloned().unwrap_or_default();
                    if returned_state != expected_state {
                        let bad_html = "<!doctype html><html><body style=\"font-family:sans-serif;padding:40px;text-align:center;\"><h2>Invalid OAuth State</h2><p>Please retry sign-in from PageLoft.</p></body></html>";
                        write_http_response(stream, "400 Bad Request", "text/html; charset=utf-8", bad_html);
                        return Err("Google OAuth state verification failed.".to_string());
                    }

                    let code = params.get("code").cloned().unwrap_or_default();
                    if code.is_empty() {
                        let missing_html = "<!doctype html><html><body style=\"font-family:sans-serif;padding:40px;text-align:center;\"><h2>Missing Authorization Code</h2><p>Please retry sign-in from PageLoft.</p></body></html>";
                        write_http_response(stream, "400 Bad Request", "text/html; charset=utf-8", missing_html);
                        return Err("Google OAuth callback did not contain an authorization code.".to_string());
                    }

                    write_http_response(stream, "200 OK", "text/html; charset=utf-8", success_html);
                    return Ok(OAuthCallbackPayload {
                        code,
                        state: returned_state,
                    });
                }
                Err(ref e) if e.kind() == std::io::ErrorKind::WouldBlock => {
                    std::thread::sleep(Duration::from_millis(100));
                }
                Err(e) => return Err(format!("OAuth loopback socket error: {e}")),
            }
        }
    })
    .await
    .map_err(|e| format!("OAuth callback task failed: {e}"))?
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    tauri::Builder::default()
        .manage(OAuthLoopbackState(Mutex::new(None)))
        .plugin(tauri_plugin_dialog::init())
        .plugin(tauri_plugin_fs::init())
        .plugin(tauri_plugin_opener::init())
        .invoke_handler(tauri::generate_handler![
            get_desktop_platform_info,
            begin_desktop_oauth_loopback,
            wait_desktop_oauth_callback
        ])
        .run(tauri::generate_context!())
        .expect("error while running PageLoft desktop application");
}
