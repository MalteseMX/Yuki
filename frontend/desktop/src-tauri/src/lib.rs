use serde::{Deserialize, Serialize};
use std::collections::BTreeMap;
use std::fs;
use std::path::PathBuf;
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};
use tauri::menu::{Menu, MenuItem};
use tauri::tray::{MouseButton, MouseButtonState, TrayIconBuilder, TrayIconEvent};
use tauri::{
    AppHandle, Emitter, Manager, PhysicalPosition, Theme, WebviewUrl, WebviewWindow,
    WebviewWindowBuilder, WindowEvent,
};
use tauri_plugin_deep_link::DeepLinkExt;
use tauri_plugin_opener::OpenerExt;
use url::Url;

const DEFAULT_WIDTH: f64 = 860.0;
const DEFAULT_HEIGHT: f64 = 620.0;
const MIN_WIDTH: f64 = 380.0;
const MIN_HEIGHT: f64 = 520.0;

#[derive(Debug, Clone, Serialize, Deserialize)]
#[serde(rename_all = "camelCase")]
struct WindowState {
    width: f64,
    height: f64,
    x: Option<i32>,
    y: Option<i32>,
    is_maximized: bool,
    theme_source: String,
}

impl Default for WindowState {
    fn default() -> Self {
        Self {
            width: DEFAULT_WIDTH,
            height: DEFAULT_HEIGHT,
            x: None,
            y: None,
            is_maximized: false,
            theme_source: "system".to_string(),
        }
    }
}

struct AppState {
    theme_source: Mutex<String>,
    pending_oauth_code: Mutex<Option<String>>,
    secure_store_lock: Mutex<()>,
    is_quitting: AtomicBool,
}

#[derive(Serialize)]
#[serde(rename_all = "camelCase")]
struct DesktopInfo {
    platform: &'static str,
    app_version: String,
    custom_window_controls: bool,
}

fn platform_name() -> &'static str {
    if cfg!(target_os = "windows") {
        "win32"
    } else if cfg!(target_os = "macos") {
        "darwin"
    } else {
        "linux"
    }
}

fn app_data_file(app: &AppHandle, name: &str) -> Option<PathBuf> {
    app.path().app_data_dir().ok().map(|dir| dir.join(name))
}

fn load_window_state(app: &AppHandle) -> WindowState {
    let Some(path) = app_data_file(app, "window-state.json") else {
        return WindowState::default();
    };
    let Ok(raw) = fs::read_to_string(path) else {
        return WindowState::default();
    };
    let mut parsed = serde_json::from_str::<WindowState>(&raw).unwrap_or_default();
    if parsed.width < MIN_WIDTH || !parsed.width.is_finite() {
        parsed.width = DEFAULT_WIDTH;
    }
    if parsed.height < MIN_HEIGHT || !parsed.height.is_finite() {
        parsed.height = DEFAULT_HEIGHT;
    }
    if !matches!(parsed.theme_source.as_str(), "system" | "light" | "dark") {
        parsed.theme_source = "system".to_string();
    }
    parsed
}

fn save_window_state(app: &AppHandle, win: &WebviewWindow) {
    let Some(path) = app_data_file(app, "window-state.json") else {
        return;
    };
    let is_maximized = win.is_maximized().unwrap_or(false);
    let scale = win.scale_factor().unwrap_or(1.0);
    let prev = load_window_state(app);

    let (width, height, x, y) = if is_maximized {
        (prev.width, prev.height, prev.x, prev.y)
    } else {
        let size = win.inner_size().ok();
        let pos = win.outer_position().ok();
        let w = size
            .map(|s| (s.width as f64 / scale).max(MIN_WIDTH))
            .unwrap_or(prev.width);
        let h = size
            .map(|s| (s.height as f64 / scale).max(MIN_HEIGHT))
            .unwrap_or(prev.height);
        (w, h, pos.map(|p| p.x), pos.map(|p| p.y))
    };

    let theme_source = app
        .state::<AppState>()
        .theme_source
        .lock()
        .map(|s| s.clone())
        .unwrap_or_else(|_| "system".to_string());

    let next = WindowState {
        width,
        height,
        x,
        y,
        is_maximized,
        theme_source,
    };

    if let Some(parent) = path.parent() {
        let _ = fs::create_dir_all(parent);
    }
    if let Ok(json) = serde_json::to_string_pretty(&next) {
        let _ = fs::write(path, json);
    }
}

fn resolve_tauri_theme(pref: &str) -> Option<Theme> {
    match pref {
        "light" => Some(Theme::Light),
        "dark" => Some(Theme::Dark),
        _ => None,
    }
}

fn read_secure_map(app: &AppHandle) -> BTreeMap<String, String> {
    let Some(path) = app_data_file(app, "secure-store.json") else {
        return BTreeMap::new();
    };
    fs::read_to_string(path)
        .ok()
        .and_then(|s| serde_json::from_str(&s).ok())
        .unwrap_or_default()
}

fn is_valid_secure_key(key: &str) -> bool {
    !key.is_empty()
        && key.len() <= 128
        && key
            .chars()
            .all(|c| c.is_ascii_alphanumeric() || matches!(c, '_' | '-' | '.' | ':'))
}

fn write_secure_map(app: &AppHandle, map: &BTreeMap<String, String>) -> Result<(), String> {
    let path = app_data_file(app, "secure-store.json")
        .ok_or_else(|| "Failed to resolve app data directory".to_string())?;
    if let Some(parent) = path.parent() {
        fs::create_dir_all(parent).map_err(|e| e.to_string())?;
    }
    let json = serde_json::to_string_pretty(map).map_err(|e| e.to_string())?;
    let tmp_path = path.with_extension("json.tmp");
    fs::write(&tmp_path, json).map_err(|e| e.to_string())?;
    #[cfg(unix)]
    {
        use std::os::unix::fs::PermissionsExt;
        let _ = fs::set_permissions(&tmp_path, fs::Permissions::from_mode(0o600));
    }
    fs::rename(&tmp_path, &path).map_err(|e| {
        let _ = fs::remove_file(&tmp_path);
        e.to_string()
    })?;
    Ok(())
}

fn extract_oauth_code(raw_url: &str) -> Option<String> {
    let parsed = Url::parse(raw_url).ok()?;
    if parsed.scheme() != "yuki" {
        return None;
    }
    let host = parsed.host_str().unwrap_or("");
    let combined = format!("/{host}{}", parsed.path());
    if !combined.contains("/auth/oauth-callback") {
        return None;
    }
    parsed
        .query_pairs()
        .find(|(k, _)| k == "code")
        .map(|(_, v)| v.into_owned())
        .filter(|v| !v.is_empty())
}

fn show_and_focus_main(app: &AppHandle) {
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.unminimize();
        let _ = win.show();
        let _ = win.set_focus();
    }
}

fn handle_deep_link_urls(app: &AppHandle, urls: &[String]) {
    for raw in urls {
        if let Some(code) = extract_oauth_code(raw) {
            show_and_focus_main(app);
            if app.emit("yuki:oauth-callback", code.clone()).is_err()
                && let Ok(mut pending) = app.state::<AppState>().pending_oauth_code.lock()
            {
                *pending = Some(code);
            }
            break;
        }
    }
}

#[tauri::command]
fn desktop_info(app: AppHandle) -> DesktopInfo {
    DesktopInfo {
        platform: platform_name(),
        app_version: app.package_info().version.to_string(),
        custom_window_controls: cfg!(target_os = "windows"),
    }
}

#[tauri::command]
fn take_pending_oauth_code(state: tauri::State<'_, AppState>) -> Option<String> {
    state
        .pending_oauth_code
        .lock()
        .ok()
        .and_then(|mut g| g.take())
}

#[tauri::command]
fn secure_get(app: AppHandle, state: tauri::State<'_, AppState>, key: String) -> Option<String> {
    if !is_valid_secure_key(&key) {
        return None;
    }
    let _guard = state.secure_store_lock.lock().ok()?;
    read_secure_map(&app).get(&key).cloned()
}

#[tauri::command]
fn secure_set(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    key: String,
    value: String,
) -> Result<(), String> {
    if !is_valid_secure_key(&key) {
        return Err("Invalid secure store key".to_string());
    }
    let _guard = state
        .secure_store_lock
        .lock()
        .map_err(|_| "Secure store lock poisoned".to_string())?;
    let mut map = read_secure_map(&app);
    map.insert(key, value);
    write_secure_map(&app, &map)
}

#[tauri::command]
fn secure_delete(
    app: AppHandle,
    state: tauri::State<'_, AppState>,
    key: String,
) -> Result<(), String> {
    if !is_valid_secure_key(&key) {
        return Ok(());
    }
    let _guard = state
        .secure_store_lock
        .lock()
        .map_err(|_| "Secure store lock poisoned".to_string())?;
    let mut map = read_secure_map(&app);
    if map.remove(&key).is_some() {
        write_secure_map(&app, &map)?;
    }
    Ok(())
}

#[tauri::command]
fn set_theme(app: AppHandle, pref: String) {
    let normalized = match pref.as_str() {
        "light" | "dark" | "system" => pref,
        _ => return,
    };
    if let Ok(mut guard) = app.state::<AppState>().theme_source.lock() {
        *guard = normalized.clone();
    }
    if let Some(win) = app.get_webview_window("main") {
        let _ = win.set_theme(resolve_tauri_theme(&normalized));
        save_window_state(&app, &win);
    }
}

#[tauri::command]
fn set_badge_count(app: AppHandle, count: i64) {
    if let Some(win) = app.get_webview_window("main") {
        let next = if count > 0 { Some(count) } else { None };
        let _ = win.set_badge_count(next);
    }
}

#[tauri::command]
fn open_external(app: AppHandle, url: String) -> Result<(), String> {
    let parsed = Url::parse(&url).map_err(|e| e.to_string())?;
    if !matches!(parsed.scheme(), "https" | "http" | "mailto") {
        return Err("Unsupported URL scheme".to_string());
    }
    app.opener()
        .open_url(parsed.as_str(), None::<&str>)
        .map_err(|e| e.to_string())
}

fn setup_tray(app: &AppHandle) -> tauri::Result<()> {
    let show_item = MenuItem::with_id(app, "show", "显示 Yuki", true, None::<&str>)?;
    let quit_item = MenuItem::with_id(app, "quit", "退出 Yuki", true, None::<&str>)?;
    let menu = Menu::with_items(app, &[&show_item, &quit_item])?;

    let mut builder = TrayIconBuilder::with_id("yuki-tray")
        .tooltip("Yuki")
        .menu(&menu)
        .show_menu_on_left_click(false)
        .on_menu_event(|app, event| match event.id().as_ref() {
            "show" => show_and_focus_main(app),
            "quit" => {
                app.state::<AppState>()
                    .is_quitting
                    .store(true, Ordering::SeqCst);
                app.exit(0);
            }
            _ => {}
        })
        .on_tray_icon_event(|tray, event| {
            if let TrayIconEvent::Click {
                button: MouseButton::Left,
                button_state: MouseButtonState::Up,
                ..
            } = event
            {
                let app = tray.app_handle();
                if let Some(win) = app.get_webview_window("main") {
                    if win.is_visible().unwrap_or(false) && win.is_focused().unwrap_or(false) {
                        let _ = win.hide();
                    } else {
                        show_and_focus_main(app);
                    }
                }
            }
        });

    if let Some(icon) = app.default_window_icon().cloned() {
        builder = builder.icon(icon);
    }

    let _ = builder.build(app)?;
    Ok(())
}

fn create_main_window(app: &AppHandle) -> tauri::Result<()> {
    let saved = load_window_state(app);
    if let Ok(mut guard) = app.state::<AppState>().theme_source.lock() {
        *guard = saved.theme_source.clone();
    }

    let (mut width, mut height) = (saved.width, saved.height);
    if let Ok(Some(monitor)) = app.primary_monitor() {
        let scale = monitor.scale_factor();
        let max_w = ((monitor.work_area().size.width as f64 / scale) * 0.85).max(MIN_WIDTH);
        let max_h = ((monitor.work_area().size.height as f64 / scale) * 0.85).max(MIN_HEIGHT);
        width = width.min(max_w);
        height = height.min(max_h);
    }

    #[allow(unused_mut)]
    let mut builder = WebviewWindowBuilder::new(app, "main", WebviewUrl::App("index.html".into()))
        .title("Yuki")
        .inner_size(width, height)
        .min_inner_size(MIN_WIDTH, MIN_HEIGHT)
        .resizable(true)
        .visible(false)
        .theme(resolve_tauri_theme(&saved.theme_source));

    #[cfg(target_os = "windows")]
    {
        builder = builder.decorations(false).shadow(true);
    }

    #[cfg(target_os = "macos")]
    {
        builder = builder
            .decorations(true)
            .title_bar_style(tauri::TitleBarStyle::Overlay)
            .hidden_title(true);
    }

    #[cfg(target_os = "linux")]
    {
        builder = builder.decorations(true);
    }

    let win = builder.build()?;

    if let (Some(x), Some(y)) = (saved.x, saved.y) {
        let _ = win.set_position(PhysicalPosition::new(x, y));
    } else {
        let _ = win.center();
    }

    if saved.is_maximized {
        let _ = win.maximize();
    }

    let _ = win.show();
    Ok(())
}

#[cfg_attr(mobile, tauri::mobile_entry_point)]
pub fn run() {
    let mut builder = tauri::Builder::default()
        .manage(AppState {
            theme_source: Mutex::new("system".to_string()),
            pending_oauth_code: Mutex::new(None),
            secure_store_lock: Mutex::new(()),
            is_quitting: AtomicBool::new(false),
        })
        .plugin(tauri_plugin_opener::init())
        .plugin(tauri_plugin_http::init())
        .plugin(tauri_plugin_deep_link::init());

    #[cfg(not(any(target_os = "android", target_os = "ios")))]
    {
        builder = builder.plugin(tauri_plugin_single_instance::init(|app, argv, _cwd| {
            let deep_links: Vec<String> = argv
                .into_iter()
                .filter(|arg| arg.starts_with("yuki://"))
                .collect();
            if !deep_links.is_empty() {
                handle_deep_link_urls(app, &deep_links);
            } else {
                show_and_focus_main(app);
            }
        }));
    }

    builder
        .invoke_handler(tauri::generate_handler![
            desktop_info,
            take_pending_oauth_code,
            secure_get,
            secure_set,
            secure_delete,
            set_theme,
            set_badge_count,
            open_external
        ])
        .setup(|app| {
            let handle = app.handle().clone();
            let _ = setup_tray(&handle);
            create_main_window(&handle)?;

            let dl_handle = handle.clone();
            app.deep_link().on_open_url(move |event| {
                let urls: Vec<String> = event.urls().into_iter().map(|u| u.to_string()).collect();
                handle_deep_link_urls(&dl_handle, &urls);
            });

            if let Ok(Some(initial)) = app.deep_link().get_current() {
                let urls: Vec<String> = initial.into_iter().map(|u| u.to_string()).collect();
                handle_deep_link_urls(&handle, &urls);
            }

            Ok(())
        })
        .on_window_event(|window, event| {
            if window.label() != "main" {
                return;
            }
            if let WindowEvent::CloseRequested { api, .. } = event {
                let app = window.app_handle();
                if let Some(webview) = app.get_webview_window("main") {
                    save_window_state(app, &webview);
                }
                let quitting = app.state::<AppState>().is_quitting.load(Ordering::SeqCst);
                if !quitting && (cfg!(target_os = "windows") || cfg!(target_os = "macos")) {
                    api.prevent_close();
                    let _ = window.hide();
                }
            }
        })
        .run(tauri::generate_context!())
        .expect("error while running Yuki desktop application");
}
