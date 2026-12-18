use crate::config::{AsrConfig, AsrEngineKind, GlossaryEntry, ProxyConfig, APP_VERSION};
use crate::proxy;
use crate::state::{AppState, ModelInstallProgress};
use bzip2::read::BzDecoder;
use futures_util::StreamExt;
use reqwest::multipart;
use std::fs;
use std::io::Write;
use std::path::{Path, PathBuf};
use std::sync::Arc;
use tar::Archive;
use tokio::process::Command;
use uuid::Uuid;

const CREATE_NO_WINDOW: u32 = 0x08000000;
const SENSEVOICE_MODEL_URL: &str = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17.tar.bz2";

pub fn find_file_recursive(root: &Path, target_name: &str) -> Option<PathBuf> {
    if !root.exists() {
        return None;
    }
    let mut stack = vec![root.to_path_buf()];
    while let Some(dir) = stack.pop() {
        let Ok(entries) = fs::read_dir(&dir) else {
            continue;
        };
        for entry in entries.flatten() {
            let path = entry.path();
            if path.is_dir() {
                stack.push(path);
            } else if path
                .file_name()
                .and_then(|s| s.to_str())
                .map(|n| n.eq_ignore_ascii_case(target_name))
                .unwrap_or(false)
            {
                return Some(path);
            }
        }
    }
    None
}

pub struct LocalSenseVoicePaths {
    pub exe: PathBuf,
    pub model: PathBuf,
    pub tokens: PathBuf,
}

pub fn resolve_local_sensevoice(model_dir: &str) -> Option<LocalSenseVoicePaths> {
    let root = Path::new(model_dir);
    let exe = find_file_recursive(root, "sherpa-onnx-offline.exe")?;
    let model = find_file_recursive(root, "model.int8.onnx")
        .or_else(|| find_file_recursive(root, "model.onnx"))?;
    let tokens = find_file_recursive(root, "tokens.txt")?;
    Some(LocalSenseVoicePaths { exe, model, tokens })
}

pub fn is_local_sensevoice_ready(model_dir: &str) -> bool {
    resolve_local_sensevoice(model_dir).is_some()
}

/// Build a standard 16kHz / 16-bit / mono PCM WAV byte buffer in memory.
pub fn pcm16_to_wav(pcm: &[u8], sample_rate: u32) -> Vec<u8> {
    let data_len = pcm.len() as u32;
    let file_len = 36u32.saturating_add(data_len);
    let byte_rate = sample_rate * 2;
    let mut wav = Vec::with_capacity(44 + pcm.len());
    wav.extend_from_slice(b"RIFF");
    wav.extend_from_slice(&file_len.to_le_bytes());
    wav.extend_from_slice(b"WAVE");
    wav.extend_from_slice(b"fmt ");
    wav.extend_from_slice(&16u32.to_le_bytes()); // PCM chunk size
    wav.extend_from_slice(&1u16.to_le_bytes()); // PCM format
    wav.extend_from_slice(&1u16.to_le_bytes()); // Mono
    wav.extend_from_slice(&sample_rate.to_le_bytes());
    wav.extend_from_slice(&byte_rate.to_le_bytes());
    wav.extend_from_slice(&2u16.to_le_bytes()); // block align
    wav.extend_from_slice(&16u16.to_le_bytes()); // bits per sample
    wav.extend_from_slice(b"data");
    wav.extend_from_slice(&data_len.to_le_bytes());
    wav.extend_from_slice(pcm);
    wav
}

/// Local coding hotword glossary post-processor.
pub fn apply_glossary(input: &str, entries: &[GlossaryEntry]) -> String {
    let mut out = input.to_string();
    for entry in entries {
        let from = entry.from.trim();
        if from.is_empty() {
            continue;
        }
        if entry.case_sensitive {
            out = out.replace(from, &entry.to);
        } else {
            out = replace_case_insensitive(&out, from, &entry.to);
        }
    }
    out.trim().to_string()
}

fn replace_case_insensitive(text: &str, needle: &str, replacement: &str) -> String {
    let lower_text = text.to_lowercase();
    let lower_needle = needle.to_lowercase();
    if lower_needle.is_empty() || !lower_text.contains(&lower_needle) {
        return text.to_string();
    }
    // Safe fallback for multi-byte UTF-8 case folding differences
    if lower_text.len() != text.len() {
        return text.replace(needle, replacement);
    }
    let mut result = String::with_capacity(text.len());
    let mut last = 0;
    for (idx, _) in lower_text.match_indices(&lower_needle) {
        result.push_str(&text[last..idx]);
        result.push_str(replacement);
        last = idx + needle.len();
    }
    result.push_str(&text[last..]);
    result
}

/// Transcribe raw 16kHz 16-bit mono PCM via the configured ASR provider, then run glossary + optional LLM polish.
pub async fn transcribe_pcm(
    cfg: &AsrConfig,
    proxy_cfg: &ProxyConfig,
    pcm: &[u8],
) -> Result<(String, String), String> {
    if pcm.len() < 3200 {
        return Err("录音时长过短，未检测到有效语音".to_string());
    }

    let raw_text = match cfg.engine {
        AsrEngineKind::SensevoiceLocal => transcribe_sensevoice_local(cfg, pcm).await?,
        AsrEngineKind::CloudOpenaiCompat => transcribe_cloud(cfg, proxy_cfg, pcm).await?,
    };

    let raw_trimmed = raw_text.trim().to_string();
    if raw_trimmed.is_empty() {
        return Err("未识别出有效文字".to_string());
    }

    let mut final_text = apply_glossary(&raw_trimmed, &cfg.glossary);
    if cfg.llm_polish_enabled
        && !cfg.llm_base_url.trim().is_empty()
        && !cfg.llm_api_key.trim().is_empty()
    {
        if let Ok(polished) = polish_with_llm(cfg, proxy_cfg, &final_text).await {
            if !polished.trim().is_empty() {
                final_text = polished.trim().to_string();
            }
        }
    }

    Ok((raw_trimmed, final_text))
}

async fn transcribe_sensevoice_local(cfg: &AsrConfig, pcm: &[u8]) -> Result<String, String> {
    let paths = resolve_local_sensevoice(&cfg.model_dir).ok_or_else(|| {
        format!(
            "本地 SenseVoice 模型未就绪（目录：{}），请在 PC 端语音设置中一键下载或切换云端 ASR",
            cfg.model_dir
        )
    })?;

    // Write temporary WAV inside model_dir/tmp (keeps C drive 100% clean)
    let tmp_dir = Path::new(&cfg.model_dir).join("tmp");
    fs::create_dir_all(&tmp_dir).map_err(|e| format!("创建音频临时目录失败: {e}"))?;
    let wav_path = tmp_dir.join(format!("utt-{}.wav", Uuid::new_v4().simple()));
    let wav_bytes = pcm16_to_wav(pcm, 16000);
    fs::write(&wav_path, &wav_bytes).map_err(|e| format!("写入临时音频失败: {e}"))?;

    let mut cmd = Command::new(&paths.exe);
    cmd.creation_flags(CREATE_NO_WINDOW)
        .arg(format!("--sense-voice-model={}", paths.model.display()))
        .arg(format!("--tokens={}", paths.tokens.display()))
        .arg("--sense-voice-use-itn=1")
        .arg("--num-threads=4");
    if cfg.language != "auto" && !cfg.language.trim().is_empty() {
        cmd.arg(format!("--sense-voice-language={}", cfg.language.trim()));
    }
    cmd.arg(&wav_path);

    let output = cmd.output().await;
    let _ = fs::remove_file(&wav_path);

    let output = output.map_err(|e| format!("启动本地 SenseVoice 失败: {e}"))?;
    if !output.status.success() {
        let stderr = String::from_utf8_lossy(&output.stderr);
        return Err(format!("本地 SenseVoice 识别失败: {}", stderr.trim()));
    }

    let combined = format!(
        "{}\n{}",
        String::from_utf8_lossy(&output.stdout),
        String::from_utf8_lossy(&output.stderr)
    );
    Ok(parse_sherpa_stdout(&combined))
}

/// sherpa-onnx-offline prints the wav path line followed by a JSON line `{ "text": "...", ... }`
/// or direct transcript text depending on version.
fn parse_sherpa_stdout(output: &str) -> String {
    let mut best = String::new();
    for line in output.lines() {
        let trimmed = line.trim();
        if trimmed.starts_with('{') && trimmed.contains("\"text\"") {
            if let Ok(v) = serde_json::from_str::<serde_json::Value>(trimmed) {
                if let Some(t) = v.get("text").and_then(|x| x.as_str()) {
                    best = t.trim().to_string();
                }
            }
        }
    }
    if !best.is_empty() {
        return best;
    }
    // Fallback: last non-diagnostic line
    output
        .lines()
        .rev()
        .map(|l| l.trim())
        .find(|l| {
            !l.is_empty()
                && !l.starts_with("Elapsed")
                && !l.starts_with("Wave duration")
                && !l.starts_with("Real time factor")
                && !l.starts_with("----")
                && !l.ends_with(".wav")
                && !l.contains("OfflineRecognizerConfig")
        })
        .unwrap_or("")
        .to_string()
}

async fn transcribe_cloud(
    cfg: &AsrConfig,
    proxy_cfg: &ProxyConfig,
    pcm: &[u8],
) -> Result<String, String> {
    let api_key = cfg.cloud_api_key.trim();
    let base_url = cfg.cloud_base_url.trim();
    if api_key.is_empty() || base_url.is_empty() {
        return Err("请先在 PC 端配置云端 ASR 接口地址与 API Key".to_string());
    }

    let wav = pcm16_to_wav(pcm, 16000);
    let (client, _) = proxy::build_http_client(proxy_cfg, 6, Some(25), None)?;

    // OpenAI / SiliconFlow / Groq / DashScope compatible multipart audio transcription
    let part = multipart::Part::bytes(wav)
        .file_name("voice.wav")
        .mime_str("audio/wav")
        .map_err(|e| e.to_string())?;
    let mut form = multipart::Form::new()
        .part("file", part)
        .text("model", cfg.cloud_model.clone());
    if cfg.language != "auto" && !cfg.language.trim().is_empty() {
        form = form.text("language", cfg.language.trim().to_string());
    }

    let resp = client
        .post(base_url)
        .bearer_auth(api_key)
        .multipart(form)
        .send()
        .await
        .map_err(|e| format!("云端 ASR 网络请求失败: {e}"))?;

    let status = resp.status();
    let body = resp.text().await.unwrap_or_default();
    if !status.is_success() {
        return Err(format!("云端 ASR 返回错误 ({status}): {body}"));
    }

    if let Ok(json) = serde_json::from_str::<serde_json::Value>(&body) {
        if let Some(t) = json.get("text").and_then(|v| v.as_str()) {
            return Ok(t.to_string());
        }
    }
    Ok(body.trim().to_string())
}

async fn polish_with_llm(
    cfg: &AsrConfig,
    proxy_cfg: &ProxyConfig,
    raw: &str,
) -> Result<String, String> {
    let (client, _) = proxy::build_http_client(proxy_cfg, 5, Some(12), None)?;

    let payload = serde_json::json!({
        "model": cfg.llm_model,
        "temperature": 0.1,
        "messages": [
            {
                "role": "system",
                "content": "你是语音转写校对助手。仅去除口语卡顿词、修正编程英文术语大小写与标点，严禁扩写或改变原意，只输出最终文本。"
            },
            { "role": "user", "content": raw }
        ]
    });

    let resp = client
        .post(cfg.llm_base_url.trim())
        .bearer_auth(cfg.llm_api_key.trim())
        .json(&payload)
        .send()
        .await
        .map_err(|e| e.to_string())?;

    let json: serde_json::Value = resp.json().await.map_err(|e| e.to_string())?;
    json.pointer("/choices/0/message/content")
        .and_then(|v| v.as_str())
        .map(|s| s.to_string())
        .ok_or_else(|| "LLM 返回空内容".to_string())
}

fn update_progress(state: &AppState, running: bool, stage: &str, percent: u8, error: Option<String>) {
    *state.model_progress.write().unwrap() = ModelInstallProgress {
        running,
        stage: stage.to_string(),
        percent,
        error,
    };
}

/// One-click downloader for official sherpa-onnx Win64 runtime + SenseVoice-Small int8 model
/// stored strictly inside `cfg.asr.model_dir` (default `D:\Develop\AI-Cache\muse-helm\`).
pub fn spawn_local_model_install(state: Arc<AppState>) -> Result<(), String> {
    {
        let p = state.model_progress.read().unwrap();
        if p.running {
            return Err("模型下载任务已在运行中".to_string());
        }
    }
    update_progress(&state, true, "正在查询 sherpa-onnx 官方 Windows 运行时...", 2, None);

    tauri::async_runtime::spawn(async move {
        let (model_dir, proxy_cfg) = {
            let cfg = state.config.read().unwrap();
            (cfg.asr.model_dir.clone(), cfg.proxy.clone())
        };
        let res = run_install_pipeline(&state, Path::new(&model_dir), &proxy_cfg).await;
        match res {
            Ok(()) => {
                update_progress(&state, false, "SenseVoice 本地引擎已就绪", 100, None);
                state.broadcast_event(
                    "state.snapshot",
                    state.snapshot_payload(),
                );
            }
            Err(err) => {
                update_progress(&state, false, "下载或解压失败", 0, Some(err));
            }
        }
    });

    Ok(())
}

fn pick_win64_runtime_asset(assets: &[serde_json::Value]) -> Option<String> {
    let candidates: Vec<(String, String)> = assets
        .iter()
        .filter_map(|a| {
            let name = a.get("name")?.as_str()?;
            let url = a.get("browser_download_url")?.as_str()?;
            let lower = name.to_ascii_lowercase();
            if lower.contains("win-x64")
                && lower.ends_with(".tar.bz2")
                && !lower.contains("cuda")
                && !lower.contains("directml")
                && !lower.contains("-jni")
                && !lower.ends_with("-lib.tar.bz2")
                && !lower.contains("debug")
            {
                Some((lower, url.to_string()))
            } else {
                None
            }
        })
        .collect();

    // Prefer self-contained static/shared MT Release no-tts runtime (contains bin/sherpa-onnx-offline.exe)
    let preferred_patterns = [
        "static-mt-release-no-tts.tar.bz2",
        "shared-mt-release-no-tts.tar.bz2",
        "static-mt-release.tar.bz2",
        "shared-mt-release.tar.bz2",
        "release-no-tts.tar.bz2",
        "release.tar.bz2",
    ];
    for pat in preferred_patterns {
        if let Some((_, url)) = candidates.iter().find(|(n, _)| n.contains(pat)) {
            return Some(url.clone());
        }
    }
    candidates.into_iter().next().map(|(_, u)| u)
}

async fn run_install_pipeline(
    state: &AppState,
    target_root: &Path,
    proxy_cfg: &ProxyConfig,
) -> Result<(), String> {
    fs::create_dir_all(target_root).map_err(|e| format!("创建模型目录失败: {e}"))?;
    let runtime_dir = target_root.join("runtime");
    let models_dir = target_root.join("models");
    let dl_dir = target_root.join("downloads");
    fs::create_dir_all(&runtime_dir).map_err(|e| e.to_string())?;
    fs::create_dir_all(&models_dir).map_err(|e| e.to_string())?;
    fs::create_dir_all(&dl_dir).map_err(|e| e.to_string())?;

    let ua = format!("Muse_Helm/{APP_VERSION}");
    let (client, active_proxy) = proxy::build_http_client(proxy_cfg, 15, None, Some(&ua))?;
    let route_hint = match active_proxy.as_deref() {
        Some(p) => format!("正在查询 sherpa-onnx 官方 Windows 运行时（代理：{p}）..."),
        None => "正在查询 sherpa-onnx 官方 Windows 运行时（直连）...".to_string(),
    };
    update_progress(state, true, &route_hint, 3, None);

    // Step 1: Download sherpa-onnx Win64 runtime if missing
    if find_file_recursive(target_root, "sherpa-onnx-offline.exe").is_none() {
        let rel_json: serde_json::Value = client
            .get("https://api.github.com/repos/k2-fsa/sherpa-onnx/releases/latest")
            .send()
            .await
            .map_err(|e| format!("查询 sherpa-onnx Release 失败: {e}"))?
            .json()
            .await
            .map_err(|e| format!("解析 Release 列表失败: {e}"))?;

        let asset_url = rel_json
            .get("assets")
            .and_then(|v| v.as_array())
            .and_then(|arr| pick_win64_runtime_asset(arr))
            .ok_or_else(|| "未在最新 Release 中找到 win-x64 可执行运行时压缩包".to_string())?;

        let runtime_tar = dl_dir.join("sherpa-onnx-win-x64.tar.bz2");
        download_with_progress(&client, &asset_url, &runtime_tar, state, "下载推理运行时", 5, 30)
            .await?;

        update_progress(state, true, "正在解压 sherpa-onnx 运行时...", 32, None);
        let tar_clone = runtime_tar.clone();
        let rt_clone = runtime_dir.clone();
        tokio::task::spawn_blocking(move || extract_tar_bz2(&tar_clone, &rt_clone))
            .await
            .map_err(|e| e.to_string())??;
        let _ = fs::remove_file(&runtime_tar);
    }

    // Step 2: Download SenseVoice-Small int8 model (~228 MB) if missing
    if find_file_recursive(target_root, "model.int8.onnx").is_none()
        || find_file_recursive(target_root, "tokens.txt").is_none()
    {
        let model_tar = dl_dir.join("sensevoice-small.tar.bz2");
        download_with_progress(
            &client,
            SENSEVOICE_MODEL_URL,
            &model_tar,
            state,
            "下载 SenseVoice-Small 模型 (~228 MB)",
            35,
            90,
        )
        .await?;

        update_progress(state, true, "正在解压 SenseVoice 模型...", 92, None);
        let tar_clone = model_tar.clone();
        let md_clone = models_dir.clone();
        tokio::task::spawn_blocking(move || extract_tar_bz2(&tar_clone, &md_clone))
            .await
            .map_err(|e| e.to_string())??;
        let _ = fs::remove_file(&model_tar);
    }

    if !is_local_sensevoice_ready(&target_root.to_string_lossy()) {
        return Err("解压完成但未检测到 sherpa-onnx-offline.exe 或 model.int8.onnx".to_string());
    }
    Ok(())
}

async fn download_with_progress(
    client: &reqwest::Client,
    url: &str,
    dest: &Path,
    state: &AppState,
    label: &str,
    start_pct: u8,
    end_pct: u8,
) -> Result<(), String> {
    update_progress(state, true, label, start_pct, None);
    let resp = client
        .get(url)
        .send()
        .await
        .map_err(|e| format!("{label} 请求失败: {e}"))?;
    if !resp.status().is_success() {
        return Err(format!("{label} HTTP 错误: {}", resp.status()));
    }
    let total = resp.content_length().unwrap_or(0);
    let mut file = fs::File::create(dest).map_err(|e| format!("创建目标文件失败: {e}"))?;
    let mut stream = resp.bytes_stream();
    let mut downloaded: u64 = 0;
    let mut last_ui_update = std::time::Instant::now();

    while let Some(chunk) = stream.next().await {
        let bytes = chunk.map_err(|e| format!("{label} 传输中断: {e}"))?;
        file.write_all(&bytes).map_err(|e| e.to_string())?;
        downloaded += bytes.len() as u64;
        if last_ui_update.elapsed() >= std::time::Duration::from_millis(180) {
            last_ui_update = std::time::Instant::now();
            if total > 0 {
                let ratio = (downloaded as f64 / total as f64).clamp(0.0, 1.0);
                let pct = start_pct + ((end_pct - start_pct) as f64 * ratio) as u8;
                let mb = downloaded as f64 / (1024.0 * 1024.0);
                let total_mb = total as f64 / (1024.0 * 1024.0);
                update_progress(
                    state,
                    true,
                    &format!("{label} ({mb:.1} / {total_mb:.1} MB)"),
                    pct,
                    None,
                );
            } else {
                let mb = downloaded as f64 / (1024.0 * 1024.0);
                update_progress(state, true, &format!("{label} ({mb:.1} MB)"), start_pct, None);
            }
        }
    }
    update_progress(state, true, label, end_pct, None);
    Ok(())
}

fn extract_tar_bz2(archive_path: &Path, dest_dir: &Path) -> Result<(), String> {
    let file = fs::File::open(archive_path).map_err(|e| format!("打开压缩包失败: {e}"))?;
    let dec = BzDecoder::new(file);
    let mut archive = Archive::new(dec);
    archive
        .unpack(dest_dir)
        .map_err(|e| format!("解压失败: {e}"))
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn wav_header_matches_pcm16_length() {
        let pcm = vec![0u8; 3200];
        let wav = pcm16_to_wav(&pcm, 16000);
        assert_eq!(wav.len(), 44 + 3200);
        assert_eq!(&wav[0..4], b"RIFF");
        assert_eq!(&wav[8..12], b"WAVE");
    }

    #[test]
    fn glossary_replaces_coding_hotwords() {
        let entries = vec![
            GlossaryEntry {
                from: "泰瑞".to_string(),
                to: "Tauri".to_string(),
                case_sensitive: false,
            },
            GlossaryEntry {
                from: "git".to_string(),
                to: "Git".to_string(),
                case_sensitive: false,
            },
        ];
        assert_eq!(
            apply_glossary("用泰瑞写一个 git 插件", &entries),
            "用Tauri写一个 Git 插件"
        );
    }

    #[test]
    fn parses_sherpa_json_output() {
        let sample = "utt.wav\n{\"text\": \"帮我重构一下 Tauri 后端\", \"timestamps\": []}\nElapsed: 0.2s";
        assert_eq!(parse_sherpa_stdout(sample), "帮我重构一下 Tauri 后端");
    }

    #[test]
    fn picks_release_exe_runtime_not_jni_or_lib() {
        let assets = vec![
            serde_json::json!({
                "name": "sherpa-onnx-v2.0.4-win-x64-jni.tar.bz2",
                "browser_download_url": "https://example/jni.tar.bz2"
            }),
            serde_json::json!({
                "name": "sherpa-onnx-v2.0.4-win-x64-static-MT-Release-no-tts-lib.tar.bz2",
                "browser_download_url": "https://example/lib.tar.bz2"
            }),
            serde_json::json!({
                "name": "sherpa-onnx-v2.0.4-win-x64-static-MT-Release-no-tts.tar.bz2",
                "browser_download_url": "https://example/static-exe.tar.bz2"
            }),
        ];
        assert_eq!(
            pick_win64_runtime_asset(&assets).as_deref(),
            Some("https://example/static-exe.tar.bz2")
        );
    }
}
