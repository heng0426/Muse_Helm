use serde::{Deserialize, Serialize};
use std::fs;
use std::path::{Component, Path, PathBuf};

pub const MANIFEST_FILE_NAME: &str = "android-update.json";

#[derive(Debug, Clone, Serialize, Deserialize, PartialEq, Eq)]
#[serde(rename_all = "camelCase")]
pub struct AndroidUpdateManifest {
    pub version_code: u64,
    pub version_name: String,
    pub file_name: String,
    pub sha256: String,
    pub size_bytes: u64,
    #[serde(default = "default_min_sdk")]
    pub min_sdk: u32,
    #[serde(default)]
    pub changelog: Vec<String>,
    #[serde(default)]
    pub published_at: Option<String>,
}

fn default_min_sdk() -> u32 {
    28
}

fn is_valid_sha256(s: &str) -> bool {
    s.len() == 64 && s.bytes().all(|b| b.is_ascii_hexdigit())
}

fn is_valid_bare_apk_name(name: &str) -> bool {
    if name.is_empty()
        || !name.to_ascii_lowercase().ends_with(".apk")
        || name.contains('/')
        || name.contains('\\')
        || name.contains(':')
        || name.contains("..")
    {
        return false;
    }
    let mut comps = Path::new(name).components();
    matches!(comps.next(), Some(Component::Normal(_))) && comps.next().is_none()
}

/// Load and validate `android-update.json` + its companion APK from a specific directory.
pub fn load_android_update_from_dir(dir: &Path) -> Option<(AndroidUpdateManifest, PathBuf)> {
    let manifest_path = dir.join(MANIFEST_FILE_NAME);
    let raw = fs::read_to_string(&manifest_path).ok()?;
    let mut manifest: AndroidUpdateManifest = serde_json::from_str(&raw).ok()?;

    manifest.version_name = manifest.version_name.trim().to_string();
    manifest.file_name = manifest.file_name.trim().to_string();
    manifest.sha256 = manifest.sha256.trim().to_ascii_lowercase();
    manifest.changelog = manifest
        .changelog
        .into_iter()
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty())
        .collect();
    manifest.published_at = manifest
        .published_at
        .map(|s| s.trim().to_string())
        .filter(|s| !s.is_empty());

    if manifest.version_code == 0
        || manifest.version_name.is_empty()
        || manifest.size_bytes == 0
        || !is_valid_sha256(&manifest.sha256)
        || !is_valid_bare_apk_name(&manifest.file_name)
    {
        return None;
    }

    let apk_path = dir.join(&manifest.file_name);
    let meta = fs::metadata(&apk_path).ok()?;
    if !meta.is_file() || meta.len() != manifest.size_bytes {
        return None;
    }

    Some((manifest, apk_path))
}

/// Resolve the active local Android OTA package from the executable directory
/// (with a debug-build fallback to `<repo>/android/dist` for `cargo tauri dev`).
pub fn resolve_android_update() -> Option<(AndroidUpdateManifest, PathBuf)> {
    if let Ok(exe) = std::env::current_exe() {
        if let Some(dir) = exe.parent() {
            if let Some(found) = load_android_update_from_dir(dir) {
                return Some(found);
            }
        }
    }

    #[cfg(debug_assertions)]
    {
        let dev_dist = Path::new(env!("CARGO_MANIFEST_DIR"))
            .join("..")
            .join("..")
            .join("android")
            .join("dist");
        if let Some(found) = load_android_update_from_dir(&dev_dist) {
            return Some(found);
        }
    }

    None
}

#[cfg(test)]
mod tests {
    use super::*;
    use uuid::Uuid;

    fn temp_dir(label: &str) -> PathBuf {
        let dir = std::env::temp_dir().join(format!("muse_helm_ota_{label}_{}", Uuid::new_v4().simple()));
        fs::create_dir_all(&dir).unwrap();
        dir
    }

    const VALID_SHA: &str = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    #[test]
    fn loads_valid_manifest_and_companion_apk() {
        let dir = temp_dir("valid");
        let apk_bytes = b"PK\x03\x04fake-apk-payload";
        fs::write(dir.join("Muse_Helm-android.apk"), apk_bytes).unwrap();
        let manifest_json = serde_json::json!({
            "versionCode": 3,
            "versionName": "1.2.0",
            "fileName": "Muse_Helm-android.apk",
            "sha256": VALID_SHA.to_ascii_uppercase(),
            "sizeBytes": apk_bytes.len(),
            "minSdk": 28,
            "changelog": ["  LAN OTA  ", ""],
            "publishedAt": "2026-12-18"
        });
        fs::write(dir.join(MANIFEST_FILE_NAME), manifest_json.to_string()).unwrap();

        let (manifest, path) = load_android_update_from_dir(&dir).expect("should load valid OTA");
        assert_eq!(manifest.version_code, 3);
        assert_eq!(manifest.version_name, "1.2.0");
        assert_eq!(manifest.sha256, VALID_SHA);
        assert_eq!(manifest.changelog, vec!["LAN OTA"]);
        assert_eq!(path, dir.join("Muse_Helm-android.apk"));

        let _ = fs::remove_dir_all(&dir);
    }

    #[test]
    fn rejects_path_traversal_size_mismatch_and_bad_sha() {
        let dir = temp_dir("rejects");
        let apk_bytes = b"12345678";
        fs::write(dir.join("Muse_Helm-android.apk"), apk_bytes).unwrap();

        // 1. Path traversal in fileName
        let traversal = serde_json::json!({
            "versionCode": 3,
            "versionName": "1.2.0",
            "fileName": "../Muse_Helm-android.apk",
            "sha256": VALID_SHA,
            "sizeBytes": apk_bytes.len()
        });
        fs::write(dir.join(MANIFEST_FILE_NAME), traversal.to_string()).unwrap();
        assert!(load_android_update_from_dir(&dir).is_none());

        // 2. Size mismatch (partial/corrupt file)
        let mismatch = serde_json::json!({
            "versionCode": 3,
            "versionName": "1.2.0",
            "fileName": "Muse_Helm-android.apk",
            "sha256": VALID_SHA,
            "sizeBytes": apk_bytes.len() + 10
        });
        fs::write(dir.join(MANIFEST_FILE_NAME), mismatch.to_string()).unwrap();
        assert!(load_android_update_from_dir(&dir).is_none());

        // 3. Invalid SHA-256
        let bad_sha = serde_json::json!({
            "versionCode": 3,
            "versionName": "1.2.0",
            "fileName": "Muse_Helm-android.apk",
            "sha256": "not-a-valid-sha",
            "sizeBytes": apk_bytes.len()
        });
        fs::write(dir.join(MANIFEST_FILE_NAME), bad_sha.to_string()).unwrap();
        assert!(load_android_update_from_dir(&dir).is_none());

        let _ = fs::remove_dir_all(&dir);
    }
}
