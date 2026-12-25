//! Phần riêng của Windows: chụp màn hình, phím tắt toàn hệ thống, khay hệ thống,
//! tự chạy cùng Windows, mã hoá DPAPI. Trên hệ khác chỉ là bản rỗng để biên dịch thử.

use crate::prefs::HotkeySpec;
use image::RgbaImage;

#[derive(Clone, Copy, Debug, PartialEq)]
pub enum Action {
    CaptureRegion,
    CaptureFull,
    CaptureRegionDelayed,
    ShowMain,
    SyncNow,
    Settings,
    Quit,
}

#[cfg(windows)]
mod imp {
    use super::*;
    use global_hotkey::hotkey::{Code, HotKey, Modifiers};
    use global_hotkey::{GlobalHotKeyEvent, GlobalHotKeyManager, HotKeyState};
    use tray_icon::menu::{Menu, MenuEvent, MenuItem, PredefinedMenuItem};
    use tray_icon::{MouseButton, MouseButtonState, TrayIcon, TrayIconBuilder, TrayIconEvent};

    pub fn capture_primary() -> Option<RgbaImage> {
        let m = xcap::Monitor::from_point(0, 0).ok()?;
        m.capture_image().ok()
    }

    fn code_for(key: &str) -> Option<Code> {
        Some(match key {
            "A" => Code::KeyA, "B" => Code::KeyB, "C" => Code::KeyC, "D" => Code::KeyD, "E" => Code::KeyE,
            "F" => Code::KeyF, "G" => Code::KeyG, "H" => Code::KeyH, "I" => Code::KeyI, "J" => Code::KeyJ,
            "K" => Code::KeyK, "L" => Code::KeyL, "M" => Code::KeyM, "N" => Code::KeyN, "O" => Code::KeyO,
            "P" => Code::KeyP, "Q" => Code::KeyQ, "R" => Code::KeyR, "S" => Code::KeyS, "T" => Code::KeyT,
            "U" => Code::KeyU, "V" => Code::KeyV, "W" => Code::KeyW, "X" => Code::KeyX, "Y" => Code::KeyY,
            "Z" => Code::KeyZ,
            "0" => Code::Digit0, "1" => Code::Digit1, "2" => Code::Digit2, "3" => Code::Digit3, "4" => Code::Digit4,
            "5" => Code::Digit5, "6" => Code::Digit6, "7" => Code::Digit7, "8" => Code::Digit8, "9" => Code::Digit9,
            "F1" => Code::F1, "F2" => Code::F2, "F3" => Code::F3, "F4" => Code::F4, "F5" => Code::F5, "F6" => Code::F6,
            "F7" => Code::F7, "F8" => Code::F8, "F9" => Code::F9, "F10" => Code::F10, "F11" => Code::F11, "F12" => Code::F12,
            _ => return None,
        })
    }

    fn to_hotkey(s: &HotkeySpec) -> Option<HotKey> {
        let mut m = Modifiers::empty();
        if s.mods & crate::prefs::MOD_CONTROL != 0 { m |= Modifiers::CONTROL; }
        if s.mods & crate::prefs::MOD_ALT != 0 { m |= Modifiers::ALT; }
        if s.mods & crate::prefs::MOD_SHIFT != 0 { m |= Modifiers::SHIFT; }
        if s.mods & crate::prefs::MOD_WIN != 0 { m |= Modifiers::SUPER; }
        Some(HotKey::new(Some(m), code_for(&s.key)?))
    }

    pub struct Hotkeys {
        mgr: GlobalHotKeyManager,
        registered: Vec<(HotKey, Action)>,
    }

    impl Hotkeys {
        pub fn new() -> Option<Hotkeys> {
            Some(Hotkeys { mgr: GlobalHotKeyManager::new().ok()?, registered: Vec::new() })
        }

        /// Đăng ký lại; trả về danh sách phím không đăng ký được.
        pub fn apply(&mut self, region: &HotkeySpec, full: &HotkeySpec, printscreen: bool) -> Vec<String> {
            for (hk, _) in self.registered.drain(..) {
                let _ = self.mgr.unregister(hk);
            }
            let mut fails = Vec::new();
            let mut want: Vec<(Option<HotKey>, Action, String)> = vec![
                (to_hotkey(region), Action::CaptureRegion, region.label()),
                (to_hotkey(full), Action::CaptureFull, full.label()),
            ];
            if printscreen {
                want.push((Some(HotKey::new(None, Code::PrintScreen)), Action::CaptureRegion, "PrintScreen".into()));
            }
            for (hk, act, label) in want {
                match hk {
                    Some(hk) => match self.mgr.register(hk) {
                        Ok(_) => self.registered.push((hk, act)),
                        Err(_) => fails.push(label),
                    },
                    None => fails.push(label),
                }
            }
            fails
        }

        pub fn poll(&self) -> Option<Action> {
            while let Ok(ev) = GlobalHotKeyEvent::receiver().try_recv() {
                if ev.state == HotKeyState::Pressed {
                    if let Some((_, a)) = self.registered.iter().find(|(hk, _)| hk.id() == ev.id) {
                        return Some(*a);
                    }
                }
            }
            None
        }
    }

    pub struct Tray {
        _icon: TrayIcon,
        items: Vec<(tray_icon::menu::MenuId, Action)>,
    }

    impl Tray {
        pub fn new(rgba: Vec<u8>, w: u32, h: u32, region_label: &str, full_label: &str) -> Option<Tray> {
            let menu = Menu::new();
            let mut items = Vec::new();
            let mk = |t: &str| MenuItem::new(t, true, None);
            let open = mk("Mở TNL SnapNote");
            let region = mk(&format!("Chụp vùng ({region_label})"));
            let full = mk(&format!("Chụp toàn màn hình ({full_label})"));
            let delayed = mk("Chụp vùng sau 3 giây");
            let sync = mk("Đồng bộ ngay");
            let settings = mk("Cài đặt");
            let quit = mk("Thoát");
            menu.append(&open).ok()?;
            menu.append(&PredefinedMenuItem::separator()).ok()?;
            menu.append(&region).ok()?;
            menu.append(&full).ok()?;
            menu.append(&delayed).ok()?;
            menu.append(&PredefinedMenuItem::separator()).ok()?;
            menu.append(&sync).ok()?;
            menu.append(&settings).ok()?;
            menu.append(&PredefinedMenuItem::separator()).ok()?;
            menu.append(&quit).ok()?;
            items.push((open.id().clone(), Action::ShowMain));
            items.push((region.id().clone(), Action::CaptureRegion));
            items.push((full.id().clone(), Action::CaptureFull));
            items.push((delayed.id().clone(), Action::CaptureRegionDelayed));
            items.push((sync.id().clone(), Action::SyncNow));
            items.push((settings.id().clone(), Action::Settings));
            items.push((quit.id().clone(), Action::Quit));
            let icon = tray_icon::Icon::from_rgba(rgba, w, h).ok()?;
            let tray = TrayIconBuilder::new()
                .with_menu(Box::new(menu))
                .with_tooltip("TNL SnapNote")
                .with_icon(icon)
                .with_menu_on_left_click(false)
                .build()
                .ok()?;
            Some(Tray { _icon: tray, items })
        }

        pub fn poll(&self) -> Option<Action> {
            while let Ok(ev) = MenuEvent::receiver().try_recv() {
                if let Some((_, a)) = self.items.iter().find(|(id, _)| *id == ev.id) {
                    return Some(*a);
                }
            }
            while let Ok(ev) = TrayIconEvent::receiver().try_recv() {
                match ev {
                    TrayIconEvent::Click { button: MouseButton::Left, button_state: MouseButtonState::Up, .. } => return Some(Action::ShowMain),
                    TrayIconEvent::DoubleClick { .. } => return Some(Action::ShowMain),
                    _ => {}
                }
            }
            None
        }
    }

    const RUN_KEY: &str = "Software\\Microsoft\\Windows\\CurrentVersion\\Run";

    pub fn set_autostart(enabled: bool) {
        use winreg::enums::{HKEY_CURRENT_USER, KEY_SET_VALUE};
        use winreg::RegKey;
        let Ok(exe) = std::env::current_exe() else { return };
        if let Ok(k) = RegKey::predef(HKEY_CURRENT_USER).open_subkey_with_flags(RUN_KEY, KEY_SET_VALUE) {
            if enabled {
                let _ = k.set_value("TNL SnapNote", &format!("\"{}\" --tray", exe.display()));
            } else {
                let _ = k.delete_value("TNL SnapNote");
            }
        }
    }

    /// Windows 11: phím PrintScreen đang mở Snipping Tool?
    pub fn printscreen_snipping_enabled() -> bool {
        use winreg::enums::HKEY_CURRENT_USER;
        use winreg::RegKey;
        RegKey::predef(HKEY_CURRENT_USER)
            .open_subkey("Control Panel\\Keyboard")
            .and_then(|k| k.get_value::<u32, _>("PrintScreenKeyForSnippingEnabled"))
            .map(|v| v != 0)
            .unwrap_or(false)
    }

    use windows_sys::Win32::Security::Cryptography::{CryptProtectData, CryptUnprotectData, CRYPT_INTEGER_BLOB};

    fn dpapi(data: &[u8], protect: bool) -> Option<Vec<u8>> {
        unsafe {
            let input = CRYPT_INTEGER_BLOB { cbData: data.len() as u32, pbData: data.as_ptr() as *mut u8 };
            let mut out = CRYPT_INTEGER_BLOB { cbData: 0, pbData: std::ptr::null_mut() };
            let ok = if protect {
                CryptProtectData(&input, std::ptr::null(), std::ptr::null(), std::ptr::null(), std::ptr::null(), 0, &mut out)
            } else {
                CryptUnprotectData(&input, std::ptr::null_mut(), std::ptr::null(), std::ptr::null(), std::ptr::null(), 0, &mut out)
            };
            if ok == 0 || out.pbData.is_null() {
                return None;
            }
            let v = std::slice::from_raw_parts(out.pbData, out.cbData as usize).to_vec();
            windows_sys::Win32::Foundation::LocalFree(out.pbData as _);
            Some(v)
        }
    }

    pub fn protect(data: &[u8]) -> Option<Vec<u8>> {
        dpapi(data, true)
    }
    pub fn unprotect(data: &[u8]) -> Option<Vec<u8>> {
        dpapi(data, false)
    }
}

#[cfg(not(windows))]
mod imp {
    use super::*;
    pub fn capture_primary() -> Option<RgbaImage> {
        None
    }
    pub struct Hotkeys;
    impl Hotkeys {
        pub fn new() -> Option<Hotkeys> {
            Some(Hotkeys)
        }
        pub fn apply(&mut self, _r: &HotkeySpec, _f: &HotkeySpec, _p: bool) -> Vec<String> {
            Vec::new()
        }
        pub fn poll(&self) -> Option<Action> {
            None
        }
    }
    pub struct Tray;
    impl Tray {
        pub fn new(_rgba: Vec<u8>, _w: u32, _h: u32, _r: &str, _f: &str) -> Option<Tray> {
            None
        }
        pub fn poll(&self) -> Option<Action> {
            None
        }
    }
    pub fn set_autostart(_enabled: bool) {}
    pub fn printscreen_snipping_enabled() -> bool {
        false
    }
    pub fn protect(_data: &[u8]) -> Option<Vec<u8>> {
        None
    }
    pub fn unprotect(_data: &[u8]) -> Option<Vec<u8>> {
        None
    }
}

pub use imp::*;

/// Biểu tượng app vẽ bằng code (khay + cửa sổ), 64×64 RGBA.
pub fn app_icon_rgba() -> (Vec<u8>, u32, u32) {
    use tiny_skia::*;
    let s = 64u32;
    let mut pm = Pixmap::new(s, s).unwrap();
    let mut p = Paint::default();
    p.anti_alias = true;
    p.set_color_rgba8(0x0F, 0x5C, 0x63, 255);
    let r = Rect::from_xywh(0.0, 0.0, 64.0, 64.0).unwrap();
    pm.fill_rect(r, &p, Transform::identity(), None);
    p.set_color_rgba8(255, 255, 255, 255);
    pm.fill_rect(Rect::from_xywh(14.0, 10.0, 36.0, 44.0).unwrap(), &p, Transform::identity(), None);
    p.set_color_rgba8(0xD9, 0x2D, 0x20, 255);
    if let Some(o) = PathBuilder::from_oval(Rect::from_xywh(19.0, 20.0, 26.0, 14.0).unwrap()) {
        pm.stroke_path(&o, &p, &Stroke { width: 3.5, ..Default::default() }, Transform::identity(), None);
    }
    p.set_color_rgba8(0x0F, 0x5C, 0x63, 255);
    pm.fill_rect(Rect::from_xywh(20.0, 40.0, 22.0, 3.0).unwrap(), &p, Transform::identity(), None);
    pm.fill_rect(Rect::from_xywh(20.0, 46.0, 14.0, 3.0).unwrap(), &p, Transform::identity(), None);
    // tiny-skia lưu premultiplied; ảnh không trong suốt nên giữ nguyên
    (pm.data().to_vec(), s, s)
}
