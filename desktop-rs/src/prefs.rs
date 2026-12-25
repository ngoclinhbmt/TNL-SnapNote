//! Cài đặt (settings.json) – cùng định dạng với bản PC b3 để chuyển sang không mất cấu hình.

use base64::Engine;
use serde_json::{json, Value};
use std::fs;
use std::path::PathBuf;

pub const MOD_ALT: u32 = 0x1;
pub const MOD_CONTROL: u32 = 0x2;
pub const MOD_SHIFT: u32 = 0x4;
pub const MOD_WIN: u32 = 0x8;

#[derive(Clone, Debug, PartialEq)]
pub struct HotkeySpec {
    pub mods: u32,
    pub key: String,
}

pub fn all_keys() -> Vec<String> {
    let mut v: Vec<String> = ('A'..='Z').map(|c| c.to_string()).collect();
    v.extend(('0'..='9').map(|c| c.to_string()));
    v.extend((1..=12).map(|n| format!("F{n}")));
    v
}

impl HotkeySpec {
    pub fn parse(s: &str, def: &HotkeySpec) -> HotkeySpec {
        let parts: Vec<&str> = s.split('+').collect();
        if parts.len() < 2 {
            return def.clone();
        }
        let mut m = 0;
        for p in &parts[..parts.len() - 1] {
            match p.to_uppercase().as_str() {
                "CTRL" => m |= MOD_CONTROL,
                "ALT" => m |= MOD_ALT,
                "SHIFT" => m |= MOD_SHIFT,
                "WIN" => m |= MOD_WIN,
                _ => {}
            }
        }
        let k = parts[parts.len() - 1].to_uppercase();
        if m == 0 || !all_keys().contains(&k) {
            def.clone()
        } else {
            HotkeySpec { mods: m, key: k }
        }
    }

    pub fn label(&self) -> String {
        let mut v = Vec::new();
        if self.mods & MOD_CONTROL != 0 {
            v.push("Ctrl".to_string());
        }
        if self.mods & MOD_ALT != 0 {
            v.push("Alt".to_string());
        }
        if self.mods & MOD_SHIFT != 0 {
            v.push("Shift".to_string());
        }
        if self.mods & MOD_WIN != 0 {
            v.push("Win".to_string());
        }
        v.push(self.key.clone());
        v.join("+")
    }

    pub fn store(&self) -> String {
        self.label().to_uppercase()
    }
}

pub fn def_region() -> HotkeySpec {
    HotkeySpec { mods: MOD_CONTROL | MOD_ALT | MOD_SHIFT, key: "S".into() }
}
pub fn def_full() -> HotkeySpec {
    HotkeySpec { mods: MOD_CONTROL | MOD_ALT | MOD_SHIFT, key: "A".into() }
}

#[derive(Clone, Debug)]
pub struct Prefs {
    pub account_email: Option<String>,
    pub account_name: Option<String>,
    pub account_photo: Option<String>,
    refresh_token_enc: Option<String>,
    pub auto_sync: bool,
    pub last_sync_at: i64,
    pub hotkey_region: HotkeySpec,
    pub hotkey_full: HotkeySpec,
    pub autostart: bool,
    pub capture_delay_ms: u64,
    pub last_card_id: Option<String>,
    pub auto_copy: bool,
    pub printscreen: bool,
}

pub fn base_dir() -> PathBuf {
    let app = std::env::var("APPDATA").map(PathBuf::from).unwrap_or_else(|_| {
        PathBuf::from(std::env::var("HOME").unwrap_or_else(|_| ".".into())).join(".config")
    });
    let p = app.join("TNL SnapNote");
    let _ = fs::create_dir_all(&p);
    p
}

fn settings_file() -> PathBuf {
    base_dir().join("settings.json")
}

fn s(v: &Value, k: &str) -> Option<String> {
    v.get(k).and_then(|x| x.as_str()).map(|x| x.to_string()).filter(|x| !x.is_empty())
}

impl Prefs {
    pub fn load() -> Prefs {
        let v: Value = fs::read_to_string(settings_file())
            .ok()
            .and_then(|t| serde_json::from_str(&t).ok())
            .unwrap_or(Value::Null);
        Prefs {
            account_email: s(&v, "accountEmail"),
            account_name: s(&v, "accountName"),
            account_photo: s(&v, "accountPhoto"),
            refresh_token_enc: s(&v, "refreshToken"),
            auto_sync: v.get("autoSync").and_then(|x| x.as_bool()).unwrap_or(true),
            last_sync_at: v.get("lastSyncAt").and_then(|x| x.as_i64()).unwrap_or(0),
            hotkey_region: HotkeySpec::parse(&s(&v, "hotkeyRegion").unwrap_or_default(), &def_region()),
            hotkey_full: HotkeySpec::parse(&s(&v, "hotkeyFull").unwrap_or_default(), &def_full()),
            autostart: v.get("autostart").and_then(|x| x.as_bool()).unwrap_or(true),
            capture_delay_ms: v.get("captureDelayMs").and_then(|x| x.as_u64()).unwrap_or(250),
            last_card_id: s(&v, "lastCardId"),
            auto_copy: v.get("autoCopy").and_then(|x| x.as_bool()).unwrap_or(true),
            printscreen: v.get("printScreen").and_then(|x| x.as_bool()).unwrap_or(false),
        }
    }

    pub fn save(&self) {
        let v = json!({
            "accountEmail": self.account_email.clone().unwrap_or_default(),
            "accountName": self.account_name.clone().unwrap_or_default(),
            "accountPhoto": self.account_photo.clone().unwrap_or_default(),
            "refreshToken": self.refresh_token_enc.clone().unwrap_or_default(),
            "autoSync": self.auto_sync,
            "lastSyncAt": self.last_sync_at,
            "hotkeyRegion": self.hotkey_region.store(),
            "hotkeyFull": self.hotkey_full.store(),
            "autostart": self.autostart,
            "captureDelayMs": self.capture_delay_ms,
            "lastCardId": self.last_card_id.clone().unwrap_or_default(),
            "autoCopy": self.auto_copy,
            "printScreen": self.printscreen,
        });
        let tmp = base_dir().join("settings.json.tmp");
        if fs::write(&tmp, serde_json::to_string_pretty(&v).unwrap_or_default()).is_ok() {
            let dst = settings_file();
            if fs::rename(&tmp, &dst).is_err() {
                let _ = fs::remove_file(&dst);
                let _ = fs::rename(&tmp, &dst);
            }
        }
    }

    pub fn refresh_token(&self) -> Option<String> {
        let enc = self.refresh_token_enc.as_ref()?;
        let b64 = base64::engine::general_purpose::STANDARD;
        if let Some(rest) = enc.strip_prefix("dpapi:") {
            let raw = b64.decode(rest).ok()?;
            let plain = crate::platform::unprotect(&raw)?;
            String::from_utf8(plain).ok()
        } else {
            String::from_utf8(b64.decode(enc).ok()?).ok()
        }
    }

    pub fn set_refresh_token(&mut self, tok: Option<&str>) {
        let b64 = base64::engine::general_purpose::STANDARD;
        self.refresh_token_enc = tok.map(|t| match crate::platform::protect(t.as_bytes()) {
            Some(p) => format!("dpapi:{}", b64.encode(p)),
            None => b64.encode(t.as_bytes()),
        });
    }

    pub fn clear_account(&mut self) {
        self.account_email = None;
        self.account_name = None;
        self.account_photo = None;
        self.refresh_token_enc = None;
        self.last_sync_at = 0;
        self.save();
    }
}
