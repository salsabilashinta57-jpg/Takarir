# Takarir — Penerjemah Video & Suara ke Bahasa Indonesia (100% Tanpa API Key)

Aplikasi web lokal ringan untuk **Termux (Android)** yang menerjemahkan video dan suara dari **semua bahasa ke Bahasa Indonesia** tanpa API key.

Repositori: `https://github.com/salsabilashinta57-jpg/Takarir`

## Fitur Utama
- **100% Tanpa API Key**: Tidak perlu mendaftar atau memasukkan kunci API.
- **Tempel Link / URL Video**: Mendukung YouTube, TikTok, Instagram, X/Twitter, dan tautan media langsung (`.mp4`, `.mp3`, dll.) via `yt-dlp`.
- **Upload File HP / Lokal**: Mendukung `.mp4`, `.mkv`, `.webm`, `.mov`, `.mp3`, `.wav`, `.m4a`, `.ogg`, `.flac` hingga 500 MB.
- **Semua Bahasa ke Bahasa Indonesia**:
  - **Subtitle URL (Tercepat)**: Mengambil subtitle/auto-caption lalu langsung diterjemahkan via `deep-translator`.
  - **Speech Gratis (Ringan di HP)**: Memecah audio per 25 detik via `ffmpeg` lalu mengenali suara menggunakan `SpeechRecognition` gratis.
  - **Whisper Offline (Opsional)**: Mendukung `openai-whisper` atau `whisper.cpp` lokal jika ingin 100% offline.
- **Dubbing Suara Bahasa Indonesia**: Putar hasil terjemahan dengan suara **Ardi (Pria)** atau **Gadis (Wanita)** via `edge-tts` gratis.
- **Ekspor Lengkap**: Unduh subtitle `.SRT` (Bahasa Indonesia / Bilingual) & salin transkrip.

## Pemasangan di Termux (Dari GitHub)

```bash
pkg update -y && pkg upgrade -y
pkg install -y python ffmpeg git unzip curl
termux-setup-storage
git clone https://github.com/salsabilashinta57-jpg/Takarir.git
cd Takarir
chmod +x install_termux.sh start.sh
./install_termux.sh
./start.sh
```

Buka browser di HP lalu akses `http://127.0.0.1:5000`.
