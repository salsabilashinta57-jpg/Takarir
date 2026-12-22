#!/data/data/com.termux/files/usr/bin/bash
set -e

export PORT="${PORT:-5000}"
echo "Menjalankan IndoSub (Tanpa API Key) di http://127.0.0.1:${PORT} ..."
echo "Tekan CTRL + C untuk menghentikan server."
python app.py
