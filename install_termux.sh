#!/data/data/com.termux/files/usr/bin/bash
set -e

echo "=================================================="
echo "  Instalasi Takarir (100% Tanpa API Key) - Termux"
echo "=================================================="

echo "[1/5] Memperbarui paket Termux..."
pkg update -y && pkg upgrade -y

echo "[2/5] Memasang Python, FFmpeg, Git, Unzip, dan Curl..."
pkg install -y python ffmpeg git unzip curl

echo "[3/5] Mengizinkan akses penyimpanan HP..."
termux-setup-storage || true

echo "[4/5] Memasang dependensi Python (tanpa API key)..."
pip install -r requirements.txt

echo "[5/5] Memberi izin eksekusi start.sh..."
chmod +x start.sh

echo ""
echo "Instalasi selesai!"
echo "Jalankan aplikasi dengan perintah: ./start.sh"
echo "Lalu buka browser HP ke: http://127.0.0.1:5000"
