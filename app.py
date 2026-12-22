#!/usr/bin/env python3
"""
IndoSub (100% Tanpa API Key)
Aplikasi Penerjemah Video & Suara Semua Bahasa -> Bahasa Indonesia.
Kompatibel dengan Termux (Android), Linux, macOS, dan Windows.
"""

import asyncio
import math
import os
import re
import shutil
import subprocess
import threading
import time
import uuid
from pathlib import Path
from typing import Dict, List, Optional, Tuple

from flask import (
    Flask,
    jsonify,
    render_template,
    request,
    send_file,
    send_from_directory,
)

# Dependensi tanpa API key
try:
    from deep_translator import GoogleTranslator
except ImportError:
    GoogleTranslator = None

try:
    import yt_dlp
except ImportError:
    yt_dlp = None

try:
    import edge_tts
except ImportError:
    edge_tts = None

try:
    import speech_recognition as sr
except ImportError:
    sr = None

BASE_DIR = Path(__file__).resolve().parent
WORK_DIR = BASE_DIR / "workspace"
UPLOAD_DIR = WORK_DIR / "uploads"
MEDIA_DIR = WORK_DIR / "media"
OUT_DIR = WORK_DIR / "outputs"
for _d in (WORK_DIR, UPLOAD_DIR, MEDIA_DIR, OUT_DIR):
    _d.mkdir(parents=True, exist_ok=True)

ALLOWED_EXTENSIONS = {
    "mp4", "mkv", "webm", "mov", "avi", "m4v", "3gp", "flv",
    "mp3", "wav", "m4a", "ogg", "flac", "aac", "opus", "wma",
}
AUDIO_EXTENSIONS = {"mp3", "wav", "m4a", "ogg", "flac", "aac", "opus", "wma"}

app = Flask(__name__)
app.config["MAX_CONTENT_LENGTH"] = 500 * 1024 * 1024  # Maks 500 MB

JOBS: Dict[str, dict] = {}
JOBS_LOCK = threading.Lock()


def update_job(job_id: str, **kwargs) -> None:
    with JOBS_LOCK:
        if job_id not in JOBS:
            JOBS[job_id] = {"id": job_id, "created_at": time.time()}
        JOBS[job_id].update(kwargs)


def allowed_file(filename: str) -> bool:
    return "." in filename and filename.rsplit(".", 1)[1].lower() in ALLOWED_EXTENSIONS


def format_timestamp_srt(seconds: float) -> str:
    seconds = max(0.0, float(seconds))
    hours = int(seconds // 3600)
    minutes = int((seconds % 3600) // 60)
    secs = int(seconds % 60)
    millis = int(round((seconds - int(seconds)) * 1000))
    if millis == 1000:
        secs += 1
        millis = 0
    return f"{hours:02d}:{minutes:02d}:{secs:02d},{millis:03d}"


def format_timestamp_vtt(seconds: float) -> str:
    return format_timestamp_srt(seconds).replace(",", ".")


def parse_timestamp_to_seconds(ts: str) -> float:
    ts = ts.strip().replace(",", ".")
    parts = ts.split(":")
    try:
        if len(parts) == 3:
            return int(parts[0]) * 3600 + int(parts[1]) * 60 + float(parts[2])
        if len(parts) == 2:
            return int(parts[0]) * 60 + float(parts[1])
        return float(parts[0])
    except ValueError:
        return 0.0


def parse_vtt_or_srt(content: str) -> List[dict]:
    """Mengurai file subtitle WebVTT atau SRT menjadi list segmen."""
    content = content.replace("\r\n", "\n").replace("\r", "\n")
    content = re.sub(r"^WEBVTT.*?\n\n", "", content, flags=re.DOTALL)
    blocks = re.split(r"\n{2,}", content.strip())
    segments: List[dict] = []
    time_re = re.compile(
        r"(\d{1,2}:)?\d{1,2}:\d{2}[.,]\d{1,3}\s*-->\s*(\d{1,2}:)?\d{1,2}:\d{2}[.,]\d{1,3}"
    )

    for block in blocks:
        lines = [ln.strip() for ln in block.split("\n") if ln.strip()]
        if not lines:
            continue
        time_idx = -1
        for i, ln in enumerate(lines):
            if time_re.search(ln):
                time_idx = i
                break
        if time_idx == -1:
            continue
        match = time_re.search(lines[time_idx])
        if not match:
            continue
        ts_pair = match.group(0).split("-->")
        start = parse_timestamp_to_seconds(ts_pair[0])
        end = parse_timestamp_to_seconds(ts_pair[1])
        raw_text = " ".join(lines[time_idx + 1 :])
        clean_text = re.sub(r"<[^>]+>", "", raw_text)
        clean_text = re.sub(r"\s+", " ", clean_text).strip()
        if not clean_text:
            continue
        if segments and segments[-1]["orig"] == clean_text:
            segments[-1]["end"] = max(segments[-1]["end"], end)
            continue
        if segments and clean_text.startswith(segments[-1]["orig"]):
            segments[-1]["orig"] = clean_text
            segments[-1]["end"] = max(segments[-1]["end"], end)
            continue
        segments.append({"start": round(start, 2), "end": round(end, 2), "orig": clean_text})
    return segments


def _translate_text_noapi(text: str) -> str:
    """Terjemah 100% tanpa API key: Google GTX -> deep-translator -> MyMemory."""
    import urllib.parse, urllib.request, json as _json

    text = (text or "").strip()
    if not text:
        return ""

    # 1. Google Translate GTX (paling cepat & stabil di Termux, tanpa API key)
    try:
        q = urllib.parse.quote(text)
        url = f"https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=id&dt=t&q={q}"
        req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(req, timeout=15) as resp:
            data = _json.loads(resp.read().decode("utf-8"))
        out = "".join(part[0] for part in data[0] if part and part[0])
        if out.strip():
            return out.strip()
    except Exception:
        pass

    # 2. Cadangan: deep-translator
    if GoogleTranslator is not None:
        try:
            out = GoogleTranslator(source="auto", target="id").translate(text)
            if out and out.strip():
                return out.strip()
        except Exception:
            pass

    # 3. Cadangan: MyMemory gratis (tanpa API key)
    try:
        q = urllib.parse.quote(text)
        url = f"https://api.mymemory.translated.net/get?q={q}&langpair=autodetect|id"
        req = urllib.request.Request(url, headers={"User-Agent": "Mozilla/5.0"})
        with urllib.request.urlopen(req, timeout=15) as resp:
            data = _json.loads(resp.read().decode("utf-8"))
        out = (data.get("responseData") or {}).get("translatedText") or ""
        if out.strip() and "QUERY LENGTH LIMIT" not in out.upper():
            return out.strip()
    except Exception:
        pass

    return text


def translate_segments_to_id(segments: List[dict], job_id: str) -> List[dict]:
    """Menerjemahkan semua bahasa ke Bahasa Indonesia tanpa API key."""
    if not segments:
        return []
    total = len(segments)
    for i, seg in enumerate(segments, 1):
        progress = 62 + int((i / max(1, total)) * 30)
        update_job(
            job_id,
            status="translating",
            progress=progress,
            message=f"Menerjemahkan ke Bahasa Indonesia ({i}/{total} segmen)...",
        )
        orig = seg.get("orig", "")
        seg["id"] = _translate_text_noapi(orig)
    return segments



def build_srt(segments: List[dict], bilingual: bool = False) -> str:
    lines = []
    for idx, seg in enumerate(segments, 1):
        lines.append(str(idx))
        lines.append(
            f"{format_timestamp_srt(seg['start'])} --> {format_timestamp_srt(seg['end'])}"
        )
        if bilingual and seg.get("orig") and seg["orig"] != seg.get("id"):
            lines.append(seg["orig"])
        lines.append(seg.get("id", seg.get("orig", "")))
        lines.append("")
    return "\n".join(lines)


def build_vtt(segments: List[dict], bilingual: bool = False) -> str:
    lines = ["WEBVTT", ""]
    for seg in segments:
        lines.append(
            f"{format_timestamp_vtt(seg['start'])} --> {format_timestamp_vtt(seg['end'])}"
        )
        if bilingual and seg.get("orig") and seg["orig"] != seg.get("id"):
            lines.append(seg["orig"])
        lines.append(seg.get("id", seg.get("orig", "")))
        lines.append("")
    return "\n".join(lines)


def get_media_duration(input_path: Path) -> float:
    """Ambil durasi media (detik) menggunakan ffprobe."""
    if not shutil.which("ffprobe"):
        return 0.0
    cmd = [
        "ffprobe", "-v", "error",
        "-show_entries", "format=duration",
        "-of", "default=noprint_wrappers=1:nokey=1",
        str(input_path),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    try:
        return max(0.0, float(proc.stdout.strip()))
    except ValueError:
        return 0.0


def extract_wav_16k(input_path: Path, output_wav: Path) -> Path:
    """Konversi audio ke WAV mono 16kHz untuk transkripsi lokal / gratis."""
    if not shutil.which("ffmpeg"):
        raise RuntimeError("ffmpeg belum terpasang di Termux. Jalankan: pkg install ffmpeg")
    cmd = [
        "ffmpeg", "-y", "-i", str(input_path),
        "-vn", "-ac", "1", "-ar", "16000", "-sample_fmt", "s16",
        str(output_wav),
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0 or not output_wav.exists():
        raise RuntimeError(f"Gagal mengekstrak audio: {proc.stderr[-300:]}")
    return output_wav


def split_wav_chunks(wav_path: Path, chunk_dir: Path, chunk_seconds: int = 25) -> List[Tuple[Path, float, float]]:
    """Pecah file WAV menjadi potongan kecil agar transkripsi ringan & akurat di HP."""
    chunk_dir.mkdir(parents=True, exist_ok=True)
    duration = get_media_duration(wav_path)
    out_pattern = str(chunk_dir / "chunk_%04d.wav")
    cmd = [
        "ffmpeg", "-y", "-i", str(wav_path),
        "-f", "segment",
        "-segment_time", str(chunk_seconds),
        "-c", "copy",
        out_pattern,
    ]
    proc = subprocess.run(cmd, capture_output=True, text=True)
    if proc.returncode != 0:
        raise RuntimeError(f"Gagal memecah audio: {proc.stderr[-250:]}")

    chunks = sorted(chunk_dir.glob("chunk_*.wav"))
    result: List[Tuple[Path, float, float]] = []
    for idx, ch in enumerate(chunks):
        start = idx * chunk_seconds
        ch_dur = get_media_duration(ch) or chunk_seconds
        end = start + ch_dur
        if duration > 0:
            end = min(end, duration)
        result.append((ch, round(start, 2), round(end, 2)))
    return result


def transcribe_free_speech_recognition(
    wav_path: Path, source_lang: str, job_id: str
) -> Tuple[List[dict], str]:
    """
    Transkripsi suara 100% TANPA API Key menggunakan SpeechRecognition
    (ringan & cepat di HP Android).
    """
    if sr is None:
        raise RuntimeError(
            "Library 'SpeechRecognition' belum terpasang. Jalankan: pip install SpeechRecognition"
        )

    chunk_dir = wav_path.parent / f"chunks_{job_id}"
    chunks = split_wav_chunks(wav_path, chunk_dir, chunk_seconds=25)
    if not chunks:
        raise RuntimeError("Audio kosong atau tidak dapat dibaca.")

    recognizer = sr.Recognizer()
    # Gunakan kode bahasa BCP-47 (default en-US jika user memilih auto)
    lang_code = "en-US" if source_lang in ("", "auto") else source_lang
    segments: List[dict] = []
    total = len(chunks)

    try:
        for i, (ch_path, start, end) in enumerate(chunks, 1):
            progress = 28 + int((i / max(1, total)) * 30)
            update_job(
                job_id,
                status="transcribing",
                progress=progress,
                message=f"Mengenali suara ({i}/{total} bagian, tanpa API key)...",
            )
            with sr.AudioFile(str(ch_path)) as source:
                audio_data = recognizer.record(source)
            try:
                text = recognizer.recognize_google(audio_data, language=lang_code)
                text = (text or "").strip()
                if text:
                    segments.append({"start": start, "end": end, "orig": text})
            except sr.UnknownValueError:
                # Bagian hening / musik saja — lewati
                continue
            except sr.RequestError as exc:
                raise RuntimeError(f"Layanan pengenalan suara tidak dapat dijangkau: {exc}")
    finally:
        shutil.rmtree(chunk_dir, ignore_errors=True)

    detected_lang = "auto" if source_lang == "auto" else source_lang.split("-")[0]
    return segments, detected_lang


def transcribe_with_local_whisper(wav_path: Path, source_lang: str, job_id: str) -> Tuple[List[dict], str]:
    """
    Transkripsi 100% OFFLINE tanpa internet & tanpa API key.
    Mendukung `openai-whisper` atau binary `whisper-cli` (whisper.cpp).
    """
    # Cek openai-whisper terlebih dahulu
    try:
        import whisper

        model_name = os.environ.get("WHISPER_MODEL", "tiny")
        update_job(
            job_id,
            status="transcribing",
            progress=35,
            message=f"Memuat model Whisper offline ({model_name})...",
        )
        model = whisper.load_model(model_name)
        kwargs = {}
        if source_lang and source_lang != "auto":
            kwargs["language"] = source_lang.split("-")[0]
        result = model.transcribe(str(wav_path), **kwargs)
        lang = result.get("language", "auto")
        segments = []
        for s in result.get("segments", []):
            text = (s.get("text") or "").strip()
            if text:
                segments.append({
                    "start": round(float(s.get("start", 0.0)), 2),
                    "end": round(float(s.get("end", 0.0)), 2),
                    "orig": text,
                })
        return segments, lang
    except ImportError:
        pass

    # Fallback: cek binary whisper.cpp (whisper-cli / main)
    whisper_bin = shutil.which("whisper-cli") or shutil.which("whisper-cpp")
    model_path = os.environ.get(
        "WHISPER_CPP_MODEL", str(BASE_DIR / "models" / "ggml-tiny.bin")
    )
    if whisper_bin and Path(model_path).exists():
        update_job(
            job_id,
            status="transcribing",
            progress=35,
            message="Menjalankan transkripsi offline whisper.cpp...",
        )
        out_prefix = str(wav_path.parent / f"wcpp_{job_id}")
        lang_flag = "auto" if source_lang in ("", "auto") else source_lang.split("-")[0]
        cmd = [
            whisper_bin, "-m", model_path, "-f", str(wav_path),
            "-l", lang_flag, "-osrt", "-of", out_prefix,
        ]
        proc = subprocess.run(cmd, capture_output=True, text=True)
        srt_file = Path(f"{out_prefix}.srt")
        if proc.returncode == 0 and srt_file.exists():
            content = srt_file.read_text(encoding="utf-8", errors="ignore")
            srt_file.unlink(missing_ok=True)
            return parse_vtt_or_srt(content), lang_flag

    raise RuntimeError(
        "Mode Whisper Offline belum terpasang. Gunakan mode 'Otomatis / Speech Gratis' "
        "(tanpa API key & ringan di HP), atau pasang whisper dengan: pip install openai-whisper"
    )


def download_url_and_subtitles(
    url: str, job_id: str
) -> Tuple[Optional[Path], Optional[Path], str, str, bool]:
    """Mengunduh video/audio & mengambil subtitle bawaan melalui yt-dlp."""
    if yt_dlp is None:
        raise RuntimeError("Library 'yt-dlp' belum terpasang. Jalankan: pip install yt-dlp")

    job_dir = MEDIA_DIR / job_id
    job_dir.mkdir(parents=True, exist_ok=True)
    out_tmpl = str(job_dir / "media.%(ext)s")

    update_job(job_id, status="downloading", progress=12, message="Mengambil info & subtitle dari tautan...")

    ydl_opts = {
        "quiet": True,
        "no_warnings": True,
        "noplaylist": True,
        "writesubtitles": True,
        "writeautomaticsub": True,
        "subtitlesformat": "vtt/srt/best",
        "subtitleslangs": ["id", "en", "ja", "ko", "zh", "zh-Hans", "ar", "es", "fr", "de", "ru", "th", "vi", "hi", "all"],
        "outtmpl": out_tmpl,
        "format": "best[height<=480][ext=mp4]/best[ext=mp4]/bestaudio/best",
        "merge_output_format": "mp4",
    }

    title = "Video URL"
    detected_lang = "auto"

    try:
        with yt_dlp.YoutubeDL(ydl_opts) as ydl:
            info = ydl.extract_info(url, download=True)
            title = info.get("title") or title
            detected_lang = info.get("language") or "auto"
    except Exception as exc:
        ydl_fallback = {
            "quiet": True,
            "no_warnings": True,
            "noplaylist": True,
            "outtmpl": out_tmpl,
            "format": "best[height<=480][ext=mp4]/best[ext=mp4]/bestaudio/best",
        }
        try:
            with yt_dlp.YoutubeDL(ydl_fallback) as ydl:
                info = ydl.extract_info(url, download=True)
                title = info.get("title") or title
                detected_lang = info.get("language") or "auto"
        except Exception:
            raise RuntimeError(f"Gagal memproses tautan video: {exc}")

    media_file: Optional[Path] = None
    sub_files: List[Path] = []
    for f in job_dir.iterdir():
        ext = f.suffix.lower().lstrip(".")
        if ext in ("vtt", "srt"):
            sub_files.append(f)
        elif ext in ALLOWED_EXTENSIONS:
            media_file = f

    selected_sub: Optional[Path] = None
    if sub_files:
        for sf in sub_files:
            if ".id." in sf.name:
                selected_sub = sf
                break
        if selected_sub is None:
            for pref in (".en.", ".ja.", ".ko.", ".zh.", ".ar.", ".es.", ".fr."):
                for sf in sub_files:
                    if pref in sf.name:
                        selected_sub = sf
                        break
                if selected_sub:
                    break
        if selected_sub is None:
            selected_sub = sub_files[0]

    is_audio = bool(media_file and media_file.suffix.lower().lstrip(".") in AUDIO_EXTENSIONS)
    return media_file, selected_sub, title, detected_lang, is_audio


def finalize_job(
    job_id: str,
    title: str,
    media_url: str,
    is_audio: bool,
    detected_lang: str,
    segments: List[dict],
) -> None:
    (OUT_DIR / f"{job_id}_id.srt").write_text(build_srt(segments, False), encoding="utf-8")
    (OUT_DIR / f"{job_id}_id.vtt").write_text(build_vtt(segments, False), encoding="utf-8")
    (OUT_DIR / f"{job_id}_bilingual.srt").write_text(build_srt(segments, True), encoding="utf-8")
    (OUT_DIR / f"{job_id}_bilingual.vtt").write_text(build_vtt(segments, True), encoding="utf-8")

    full_text_id = " ".join(s.get("id", "") for s in segments).strip()

    update_job(
        job_id,
        status="done",
        progress=100,
        message="Selesai diterjemahkan ke Bahasa Indonesia!",
        title=title,
        media_url=media_url,
        is_audio=is_audio,
        detected_lang=detected_lang,
        segments=segments,
        full_text_id=full_text_id,
        vtt_id_url=f"/api/download/{job_id}/vtt_id",
        vtt_bi_url=f"/api/download/{job_id}/vtt_bi",
        srt_id_url=f"/api/download/{job_id}/srt_id",
        srt_bi_url=f"/api/download/{job_id}/srt_bi",
    )


def worker_process_url(job_id: str, url: str, mode: str, source_lang: str) -> None:
    try:
        media_file, sub_file, title, detected_lang, is_audio = download_url_and_subtitles(url, job_id)
        segments: List[dict] = []

        if sub_file and mode in ("auto", "subtitle"):
            update_job(job_id, status="parsing", progress=40, message="Membaca subtitle asli video...")
            content = sub_file.read_text(encoding="utf-8", errors="ignore")
            segments = parse_vtt_or_srt(content)

        if not segments:
            if media_file is None:
                raise RuntimeError("Tidak ditemukan video/audio maupun subtitle pada tautan tersebut.")
            update_job(job_id, status="transcribing", progress=25, message="Mengekstrak audio 16kHz...")
            wav_tmp = MEDIA_DIR / job_id / "audio_16k.wav"
            extract_wav_16k(media_file, wav_tmp)
            try:
                if mode == "whisper":
                    segments, detected_lang = transcribe_with_local_whisper(wav_tmp, source_lang, job_id)
                else:
                    segments, detected_lang = transcribe_free_speech_recognition(wav_tmp, source_lang, job_id)
            finally:
                wav_tmp.unlink(missing_ok=True)

        if not segments:
            raise RuntimeError("Tidak ada suara atau teks yang dapat dikenali dari video ini.")

        if detected_lang == "id" and sub_file and ".id." in sub_file.name:
            for seg in segments:
                seg["id"] = seg["orig"]
        else:
            segments = translate_segments_to_id(segments, job_id)

        media_url = f"/media/{job_id}/{media_file.name}" if media_file else ""
        finalize_job(job_id, title, media_url, is_audio, detected_lang, segments)

    except Exception as exc:
        update_job(job_id, status="error", progress=0, message=str(exc))


def worker_process_local(job_id: str, file_path: Path, orig_name: str, mode: str, source_lang: str) -> None:
    try:
        is_audio = file_path.suffix.lower().lstrip(".") in AUDIO_EXTENSIONS
        update_job(job_id, status="transcribing", progress=18, message="Mengekstrak audio dari file lokal...")
        wav_tmp = UPLOAD_DIR / f"{job_id}_16k.wav"
        extract_wav_16k(file_path, wav_tmp)
        try:
            if mode == "whisper":
                segments, detected_lang = transcribe_with_local_whisper(wav_tmp, source_lang, job_id)
            else:
                segments, detected_lang = transcribe_free_speech_recognition(wav_tmp, source_lang, job_id)
        finally:
            wav_tmp.unlink(missing_ok=True)

        if not segments:
            raise RuntimeError("Tidak ada ucapan yang terdeteksi di file ini.")

        segments = translate_segments_to_id(segments, job_id)
        media_url = f"/uploads/{file_path.name}"
        finalize_job(job_id, orig_name, media_url, is_audio, detected_lang, segments)

    except Exception as exc:
        update_job(job_id, status="error", progress=0, message=str(exc))


# ==================== ROUTES ====================

@app.route("/")
def index():
    return render_template("index.html")


@app.route("/api/process-url", methods=["POST"])
def api_process_url():
    data = request.get_json(silent=True) or {}
    url = (data.get("url") or "").strip()
    mode = (data.get("mode") or "auto").strip()
    source_lang = (data.get("source_lang") or "auto").strip()

    if not url or not re.match(r"^https?://", url, re.I):
        return jsonify({"error": "Masukkan link / URL video yang valid (http:// atau https://)."}), 400

    job_id = uuid.uuid4().hex[:10]
    update_job(job_id, status="queued", progress=5, message="Menyiapkan pemrosesan tautan...")
    t = threading.Thread(target=worker_process_url, args=(job_id, url, mode, source_lang), daemon=True)
    t.start()
    return jsonify({"job_id": job_id})


@app.route("/api/upload", methods=["POST"])
def api_upload():
    if "file" not in request.files:
        return jsonify({"error": "Tidak ada file yang dipilih."}), 400
    file = request.files["file"]
    if not file.filename:
        return jsonify({"error": "Nama file kosong."}), 400
    if not allowed_file(file.filename):
        return jsonify({"error": "Format file tidak didukung. Gunakan MP4, MKV, WEBM, MP3, WAV, M4A, OGG, dll."}), 400

    mode = (request.form.get("mode") or "auto").strip()
    source_lang = (request.form.get("source_lang") or "auto").strip()

    orig_name = file.filename
    ext = orig_name.rsplit(".", 1)[1].lower()
    job_id = uuid.uuid4().hex[:10]
    save_path = UPLOAD_DIR / f"{job_id}.{ext}"
    file.save(save_path)

    update_job(job_id, status="queued", progress=5, message="File berhasil diunggah, menyiapkan transkripsi...")
    t = threading.Thread(target=worker_process_local, args=(job_id, save_path, orig_name, mode, source_lang), daemon=True)
    t.start()
    return jsonify({"job_id": job_id})


@app.route("/api/status/<job_id>")
def api_status(job_id: str):
    with JOBS_LOCK:
        job = JOBS.get(job_id)
    if not job:
        return jsonify({"error": "Tugas tidak ditemukan."}), 404
    return jsonify(job)


@app.route("/api/download/<job_id>/<kind>")
def api_download(job_id: str, kind: str):
    mapping = {
        "srt_id": (OUT_DIR / f"{job_id}_id.srt", f"indosub_{job_id}_id.srt", "application/x-subrip"),
        "vtt_id": (OUT_DIR / f"{job_id}_id.vtt", f"indosub_{job_id}_id.vtt", "text/vtt"),
        "srt_bi": (OUT_DIR / f"{job_id}_bilingual.srt", f"indosub_{job_id}_bilingual.srt", "application/x-subrip"),
        "vtt_bi": (OUT_DIR / f"{job_id}_bilingual.vtt", f"indosub_{job_id}_bilingual.vtt", "text/vtt"),
    }
    item = mapping.get(kind)
    if not item or not item[0].exists():
        return jsonify({"error": "File subtitle belum tersedia."}), 404
    return send_file(item[0], mimetype=item[2], as_attachment=kind.startswith("srt"), download_name=item[1])


@app.route("/api/tts", methods=["POST"])
def api_tts():
    """Menghasilkan suara Bahasa Indonesia (MP3) 100% gratis tanpa API key."""
    data = request.get_json(silent=True) or {}
    text = (data.get("text") or "").strip()
    voice = (data.get("voice") or "id-ID-ArdiNeural").strip()
    if voice not in ("id-ID-ArdiNeural", "id-ID-GadisNeural"):
        voice = "id-ID-ArdiNeural"

    if not text:
        return jsonify({"error": "Teks kosong."}), 400
    if len(text) > 3500:
        text = text[:3500]
    if edge_tts is None:
        return jsonify({"error": "Library 'edge-tts' belum terpasang."}), 500

    tts_path = OUT_DIR / f"tts_{uuid.uuid4().hex[:8]}.mp3"

    async def _gen():
        communicate = edge_tts.Communicate(text, voice)
        await communicate.save(str(tts_path))

    try:
        asyncio.run(_gen())
        return send_file(tts_path, mimetype="audio/mpeg", download_name="terjemahan_id.mp3")
    except Exception as exc:
        return jsonify({"error": f"Gagal membuat suara dubbing: {exc}"}), 500


@app.route("/media/<job_id>/<path:filename>")
def serve_media(job_id: str, filename: str):
    return send_from_directory(MEDIA_DIR / job_id, filename)


@app.route("/uploads/<path:filename>")
def serve_upload(filename: str):
    return send_from_directory(UPLOAD_DIR, filename)


@app.route("/api/health")
def api_health():
    return jsonify({
        "status": "ok",
        "no_api_key": True,
        "ffmpeg": bool(shutil.which("ffmpeg")),
        "yt_dlp": yt_dlp is not None,
        "speech_recognition": sr is not None,
        "deep_translator": GoogleTranslator is not None,
        "edge_tts": edge_tts is not None,
    })


if __name__ == "__main__":
    port = int(os.environ.get("PORT", "5000"))
    print("=" * 56)
    print("  IndoSub (100% Tanpa API Key) -> Bahasa Indonesia")
    print(f"  Buka di browser HP : http://127.0.0.1:{port}")
    print("=" * 56)
    app.run(host="0.0.0.0", port=port, debug=False)
