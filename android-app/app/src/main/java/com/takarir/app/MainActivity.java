package com.takarir.app;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.MediaController;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class MainActivity extends Activity {

    private static final int REQ_PICK_MEDIA = 101;
    private static final int REQ_PICK_SUB = 102;
    private static final int REQ_AUDIO_PERM = 103;

    private static final String[] LANG_LABELS = {
            "Deteksi Otomatis (Terjemah)",
            "Inggris (en-US)",
            "Jepang (ja-JP)",
            "Korea (ko-KR)",
            "Mandarin (zh-CN)",
            "Arab (ar-SA)",
            "Spanyol (es-ES)",
            "Prancis (fr-FR)",
            "Jerman (de-DE)",
            "Rusia (ru-RU)",
            "Thailand (th-TH)",
            "Vietnam (vi-VN)",
            "Hindi (hi-IN)",
            "Melayu (ms-MY)"
    };
    private static final String[] LANG_CODES = {
            "en-US", "en-US", "ja-JP", "ko-KR", "zh-CN", "ar-SA",
            "es-ES", "fr-FR", "de-DE", "ru-RU", "th-TH", "vi-VN", "hi-IN", "ms-MY"
    };

    private static class SubtitleItem {
        long startMs;
        long endMs;
        String orig;
        String idText;

        SubtitleItem(long startMs, long endMs, String orig) {
            this.startMs = startMs;
            this.endMs = endMs;
            this.orig = orig;
            this.idText = orig;
        }
    }

    private EditText urlInput;
    private Spinner langSpinner;
    private VideoView videoView;
    private TextView overlaySubtitle;
    private TextView statusText;
    private LinearLayout transcriptContainer;
    private Button btnMicLive;

    private final List<SubtitleItem> subtitles = new ArrayList<>();
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler handler = new Handler(Looper.getMainLooper());

    private TextToSpeech tts;
    private SpeechRecognizer speechRecognizer;
    private boolean isListeningLive = false;
    private Uri currentMediaUri = null;
    private String lastFullTranslation = "";

    private final Runnable syncRunnable = new Runnable() {
        @Override
        public void run() {
            if (videoView != null && videoView.isPlaying() && !subtitles.isEmpty()) {
                long pos = videoView.getCurrentPosition();
                String shown = "";
                for (SubtitleItem s : subtitles) {
                    if (pos >= s.startMs && pos <= s.endMs) {
                        shown = s.idText;
                        break;
                    }
                }
                overlaySubtitle.setText(shown);
                overlaySubtitle.setVisibility(shown.isEmpty() ? View.GONE : View.VISIBLE);
            }
            handler.postDelayed(this, 250);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        tts = new TextToSpeech(this, status -> {
            if (status == TextToSpeech.SUCCESS) {
                tts.setLanguage(new Locale("id", "ID"));
            }
        });

        setContentView(buildUi());
        handler.post(syncRunnable);
    }

    private View buildUi() {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.parseColor("#0F172A"));

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(22), dp(16), dp(32));
        scroll.addView(root);

        // Header
        TextView title = new TextView(this);
        title.setText("Takarir");
        title.setTextColor(Color.parseColor("#38BDF8"));
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 26);
        title.setTypeface(null, Typeface.BOLD);
        title.setGravity(Gravity.CENTER);
        root.addView(title);

        TextView sub = new TextView(this);
        sub.setText("Penerjemah Video & Suara → Bahasa Indonesia (100% Tanpa API Key)");
        sub.setTextColor(Color.parseColor("#94A3B8"));
        sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        sub.setGravity(Gravity.CENTER);
        sub.setPadding(0, dp(2), 0, dp(14));
        root.addView(sub);

        // Card Input
        LinearLayout card = makeCard();
        root.addView(card, matchWrapWithMargin(0, 0, 0, dp(12)));

        card.addView(makeLabel("Tempel Link / URL Video (MP4 / WebM / M3U8 / YouTube)"));
        urlInput = new EditText(this);
        urlInput.setHint("https://...");
        urlInput.setHintTextColor(Color.parseColor("#64748B"));
        urlInput.setTextColor(Color.WHITE);
        urlInput.setSingleLine(true);
        urlInput.setPadding(dp(12), dp(10), dp(12), dp(10));
        urlInput.setBackground(makeRoundedBg("#0B1222", "#334155", 10));
        card.addView(urlInput, matchWrapWithMargin(0, dp(4), 0, dp(10)));

        LinearLayout rowPick = new LinearLayout(this);
        rowPick.setOrientation(LinearLayout.HORIZONTAL);
        Button btnPickVideo = makeButton("Pilih Video/Audio HP", "#1E293B", "#38BDF8");
        btnPickVideo.setOnClickListener(v -> pickMedia());
        Button btnPickSub = makeButton("Pilih Subtitle (.SRT)", "#1E293B", "#A78BFA");
        btnPickSub.setOnClickListener(v -> pickSubtitle());
        LinearLayout.LayoutParams lpLeft = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpLeft.setMargins(0, 0, dp(6), 0);
        LinearLayout.LayoutParams lpRight = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lpRight.setMargins(dp(6), 0, 0, 0);
        rowPick.addView(btnPickVideo, lpLeft);
        rowPick.addView(btnPickSub, lpRight);
        card.addView(rowPick, matchWrapWithMargin(0, 0, 0, dp(10)));

        card.addView(makeLabel("Bahasa Sumber Audio"));
        langSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, LANG_LABELS);
        langSpinner.setAdapter(adapter);
        langSpinner.setBackground(makeRoundedBg("#0B1222", "#334155", 10));
        card.addView(langSpinner, matchWrapWithMargin(0, dp(4), 0, dp(12)));

        Button btnPlayUrl = makeButton("Putar & Terjemahkan Link / File", "#0EA5E9", "#0B1222");
        btnPlayUrl.setOnClickListener(v -> handlePlayAndTranslate());
        card.addView(btnPlayUrl, matchWrapWithMargin(0, 0, 0, dp(8)));

        btnMicLive = makeButton("Mulai Terjemah Suara Live (Semua Bahasa → ID)", "#16A34A", "#FFFFFF");
        btnMicLive.setOnClickListener(v -> toggleLiveSpeech());
        card.addView(btnMicLive);

        statusText = new TextView(this);
        statusText.setText("Siap digunakan. Tempel URL atau pilih file dari HP.");
        statusText.setTextColor(Color.parseColor("#CBD5E1"));
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        statusText.setPadding(0, dp(10), 0, 0);
        card.addView(statusText);

        // Video Player + Overlay Subtitle
        FrameLayout playerFrame = new FrameLayout(this);
        playerFrame.setBackgroundColor(Color.BLACK);
        playerFrame.setMinimumHeight(dp(220));
        root.addView(playerFrame, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(230)));

        videoView = new VideoView(this);
        FrameLayout.LayoutParams vvParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER);
        playerFrame.addView(videoView, vvParams);
        MediaController mc = new MediaController(this);
        mc.setAnchorView(videoView);
        videoView.setMediaController(mc);

        overlaySubtitle = new TextView(this);
        overlaySubtitle.setTextColor(Color.WHITE);
        overlaySubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        overlaySubtitle.setTypeface(null, Typeface.BOLD);
        overlaySubtitle.setGravity(Gravity.CENTER);
        overlaySubtitle.setPadding(dp(12), dp(6), dp(12), dp(6));
        overlaySubtitle.setBackgroundColor(Color.argb(185, 0, 0, 0));
        overlaySubtitle.setVisibility(View.GONE);
        FrameLayout.LayoutParams ovParams = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        ovParams.setMargins(dp(12), 0, dp(12), dp(28));
        playerFrame.addView(overlaySubtitle, ovParams);

        // Action Buttons
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        Button btnSpeak = makeButton("Suara Dubbing (ID)", "#1E293B", "#38BDF8");
        btnSpeak.setOnClickListener(v -> speakIndonesian());
        Button btnSaveSrt = makeButton("Simpan .SRT (ID)", "#1E293B", "#22C55E");
        btnSaveSrt.setOnClickListener(v -> saveSrtFile());
        actions.addView(btnSpeak, lpLeft);
        actions.addView(btnSaveSrt, lpRight);
        root.addView(actions, matchWrapWithMargin(0, dp(12), 0, dp(12)));

        // Transcript List Card
        LinearLayout listCard = makeCard();
        TextView listHeader = makeLabel("Hasil Terjemahan Bahasa Indonesia");
        listHeader.setTextColor(Color.parseColor("#38BDF8"));
        listHeader.setTypeface(null, Typeface.BOLD);
        listCard.addView(listHeader, matchWrapWithMargin(0, 0, 0, dp(8)));

        transcriptContainer = new LinearLayout(this);
        transcriptContainer.setOrientation(LinearLayout.VERTICAL);
        listCard.addView(transcriptContainer);
        root.addView(listCard);

        return scroll;
    }

    private void pickMedia() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"video/*", "audio/*"});
        startActivityForResult(Intent.createChooser(i, "Pilih Video atau Audio"), REQ_PICK_MEDIA);
    }

    private void pickSubtitle() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        startActivityForResult(Intent.createChooser(i, "Pilih File Subtitle (.srt / .vtt)"), REQ_PICK_SUB);
    }

    private void handlePlayAndTranslate() {
        String url = urlInput.getText().toString().trim();
        if (!url.isEmpty()) {
            currentMediaUri = Uri.parse(url);
            playUri(currentMediaUri);
            String ytId = extractYoutubeId(url);
            if (ytId != null) {
                setStatus("Mengambil subtitle YouTube & menerjemahkan ke Bahasa Indonesia...");
                executor.execute(() -> fetchYoutubeCaptions(ytId));
            } else {
                setStatus("Video diputar. Ketuk 'Mulai Terjemah Suara Live' atau pilih file .SRT.");
            }
        } else if (currentMediaUri != null) {
            playUri(currentMediaUri);
            if (!subtitles.isEmpty()) {
                setStatus("Memutar file lokal dengan subtitle Bahasa Indonesia.");
            } else {
                setStatus("File lokal diputar. Pilih file .SRT atau ketuk 'Mulai Terjemah Suara Live'.");
            }
        } else {
            Toast.makeText(this, "Tempel link video atau pilih file dari HP dulu.", Toast.LENGTH_SHORT).show();
        }
    }

    private void playUri(Uri uri) {
        try {
            videoView.setVideoURI(uri);
            videoView.start();
        } catch (Exception e) {
            setStatus("Gagal memutar video: " + e.getMessage());
        }
    }

    private void toggleLiveSpeech() {
        if (isListeningLive) {
            stopLiveSpeech();
            return;
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_AUDIO_PERM);
            return;
        }
        startLiveSpeech();
    }

    private void startLiveSpeech() {
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            setStatus("Pengenalan suara tidak tersedia di perangkat ini.");
            return;
        }
        isListeningLive = true;
        btnMicLive.setText("Hentikan Terjemah Suara Live");
        btnMicLive.setBackground(makeRoundedBg("#DC2626", "#EF4444", 10));
        setStatus("Mendengarkan suara & menerjemahkan ke Bahasa Indonesia...");

        if (speechRecognizer == null) {
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(this);
            speechRecognizer.setRecognitionListener(new RecognitionListener() {
                @Override public void onReadyForSpeech(Bundle params) {}
                @Override public void onBeginningOfSpeech() {}
                @Override public void onRmsChanged(float rmsdB) {}
                @Override public void onBufferReceived(byte[] buffer) {}
                @Override public void onEndOfSpeech() {}
                @Override public void onError(int error) {
                    if (isListeningLive) handler.postDelayed(() -> restartListening(), 400);
                }
                @Override public void onResults(Bundle results) {
                    ArrayList<String> list = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        final String heard = list.get(0);
                        executor.execute(() -> {
                            String idText = translateNoApi(heard);
                            handler.post(() -> {
                                long pos = videoView != null && videoView.isPlaying() ? videoView.getCurrentPosition() : System.currentTimeMillis() % 1000000;
                                SubtitleItem item = new SubtitleItem(pos, pos + 4000, heard);
                                item.idText = idText;
                                subtitles.add(item);
                                overlaySubtitle.setText(idText);
                                overlaySubtitle.setVisibility(View.VISIBLE);
                                lastFullTranslation = (lastFullTranslation + " " + idText).trim();
                                appendTranscriptRow(item);
                            });
                        });
                    }
                    if (isListeningLive) handler.postDelayed(() -> restartListening(), 250);
                }
                @Override public void onPartialResults(Bundle partialResults) {
                    ArrayList<String> list = partialResults.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (list != null && !list.isEmpty()) {
                        overlaySubtitle.setText(list.get(0));
                        overlaySubtitle.setVisibility(View.VISIBLE);
                    }
                }
                @Override public void onEvent(int eventType, Bundle params) {}
            });
        }
        restartListening();
    }

    private void restartListening() {
        if (!isListeningLive || speechRecognizer == null) return;
        String lang = LANG_CODES[Math.max(0, langSpinner.getSelectedItemPosition())];
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        speechRecognizer.startListening(intent);
    }

    private void stopLiveSpeech() {
        isListeningLive = false;
        if (speechRecognizer != null) {
            speechRecognizer.stopListening();
        }
        btnMicLive.setText("Mulai Terjemah Suara Live (Semua Bahasa → ID)");
        btnMicLive.setBackground(makeRoundedBg("#16A34A", "#22C55E", 10));
        setStatus("Terjemah suara live dihentikan.");
    }

    private void fetchYoutubeCaptions(String videoId) {
        String[] tryLangs = {"id", "en", "ja", "ko", "zh-Hans", "ar", "es", "fr"};
        for (String lang : tryLangs) {
            try {
                String api = "https://www.youtube.com/api/timedtext?v=" + videoId + "&lang=" + lang + "&fmt=vtt";
                String body = httpGet(api);
                if (body != null && body.contains("-->")) {
                    List<SubtitleItem> parsed = parseSubtitleText(body);
                    if (!parsed.isEmpty()) {
                        translateSubtitleList(parsed, lang.equals("id"));
                        return;
                    }
                }
            } catch (Exception ignored) {
            }
        }
        handler.post(() -> setStatus("YouTube tidak menyediakan subtitle publik untuk video ini. Gunakan tombol 'Mulai Terjemah Suara Live' atau pilih file .SRT."));
    }

    private void translateSubtitleList(List<SubtitleItem> items, boolean alreadyId) {
        StringBuilder full = new StringBuilder();
        int total = items.size();
        for (int i = 0; i < total; i++) {
            SubtitleItem s = items.get(i);
            s.idText = alreadyId ? s.orig : translateNoApi(s.orig);
            full.append(s.idText).append(" ");
            final int idx = i + 1;
            if (idx % 3 == 0 || idx == total) {
                handler.post(() -> setStatus("Menerjemahkan ke Bahasa Indonesia (" + idx + "/" + total + ")..."));
            }
        }
        handler.post(() -> {
            subtitles.clear();
            subtitles.addAll(items);
            lastFullTranslation = full.toString().trim();
            renderTranscript();
            setStatus("Selesai! " + total + " baris subtitle Bahasa Indonesia siap ditonton.");
        });
    }

    private String translateNoApi(String text) {
        if (TextUtils.isEmpty(text)) return "";
        // 1. Google Translate GTX (gratis, tanpa API key)
        try {
            String q = URLEncoder.encode(text, "UTF-8");
            String url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=id&dt=t&q=" + q;
            String raw = httpGet(url);
            if (raw != null) {
                JSONArray root = new JSONArray(raw);
                JSONArray sentences = root.getJSONArray(0);
                StringBuilder out = new StringBuilder();
                for (int i = 0; i < sentences.length(); i++) {
                    JSONArray seg = sentences.getJSONArray(i);
                    out.append(seg.optString(0, ""));
                }
                if (out.length() > 0) return out.toString().trim();
            }
        } catch (Exception ignored) {
        }
        // 2. Fallback: MyMemory gratis (tanpa API key)
        try {
            String q = URLEncoder.encode(text, "UTF-8");
            String url = "https://api.mymemory.translated.net/get?q=" + q + "&langpair=autodetect|id";
            String raw = httpGet(url);
            if (raw != null) {
                JSONObject obj = new JSONObject(raw);
                String out = obj.getJSONObject("responseData").optString("translatedText", "");
                if (!out.isEmpty() && !out.toUpperCase().contains("QUERY LENGTH LIMIT")) {
                    return out.trim();
                }
            }
        } catch (Exception ignored) {
        }
        return text;
    }

    private String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setRequestProperty("User-Agent", "Mozilla/5.0");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(12000);
        if (conn.getResponseCode() != 200) return null;
        BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8));
        StringBuilder sb = new StringBuilder();
        String line;
        while ((line = br.readLine()) != null) sb.append(line).append('\n');
        br.close();
        return sb.toString();
    }

    private List<SubtitleItem> parseSubtitleText(String content) {
        List<SubtitleItem> result = new ArrayList<>();
        String normalized = content.replace("\r\n", "\n").replace("\r", "\n");
        String[] blocks = normalized.split("\n{2,}");
        Pattern timeRe = Pattern.compile("(\\d{1,2}:)?\\d{1,2}:\\d{2}[.,]\\d{1,3}\\s*-->\\s*(\\d{1,2}:)?\\d{1,2}:\\d{2}[.,]\\d{1,3}");
        for (String block : blocks) {
            String[] lines = block.trim().split("\n");
            int timeIdx = -1;
            Matcher m = null;
            for (int i = 0; i < lines.length; i++) {
                Matcher mm = timeRe.matcher(lines[i]);
                if (mm.find()) {
                    timeIdx = i;
                    m = mm;
                    break;
                }
            }
            if (timeIdx == -1 || m == null) continue;
            String[] pair = m.group(0).split("-->");
            long start = parseMs(pair[0]);
            long end = parseMs(pair[1]);
            StringBuilder txt = new StringBuilder();
            for (int i = timeIdx + 1; i < lines.length; i++) {
                txt.append(lines[i]).append(" ");
            }
            String clean = txt.toString().replaceAll("<[^>]+>", "").replaceAll("\\s+", " ").trim();
            if (!clean.isEmpty()) {
                result.add(new SubtitleItem(start, end, clean));
            }
        }
        return result;
    }

    private long parseMs(String ts) {
        String[] p = ts.trim().replace(',', '.').split(":");
        try {
            if (p.length == 3) {
                return (Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60) * 1000
                        + (long) (Double.parseDouble(p[2]) * 1000);
            } else if (p.length == 2) {
                return Long.parseLong(p[0]) * 60000 + (long) (Double.parseDouble(p[1]) * 1000);
            }
        } catch (Exception ignored) {}
        return 0;
    }

    private String formatSrtTime(long ms) {
        long h = ms / 3600000;
        long m = (ms % 3600000) / 60000;
        long s = (ms % 60000) / 1000;
        long mil = ms % 1000;
        return String.format(Locale.US, "%02d:%02d:%02d,%03d", h, m, s, mil);
    }

    private String extractYoutubeId(String url) {
        Pattern p = Pattern.compile("(?:youtu\\.be/|v=|shorts/)([A-Za-z0-9_-]{11})");
        Matcher m = p.matcher(url);
        return m.find() ? m.group(1) : null;
    }

    private void speakIndonesian() {
        if (lastFullTranslation.isEmpty()) {
            Toast.makeText(this, "Belum ada hasil terjemahan untuk dibacakan.", Toast.LENGTH_SHORT).show();
            return;
        }
        String sample = lastFullTranslation.length() > 3500
                ? lastFullTranslation.substring(0, 3500) : lastFullTranslation;
        tts.speak(sample, TextToSpeech.QUEUE_FLUSH, null, "takarir_tts");
    }

    private void saveSrtFile() {
        if (subtitles.isEmpty()) {
            Toast.makeText(this, "Belum ada subtitle untuk disimpan.", Toast.LENGTH_SHORT).show();
            return;
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < subtitles.size(); i++) {
            SubtitleItem s = subtitles.get(i);
            sb.append(i + 1).append('\n')
              .append(formatSrtTime(s.startMs)).append(" --> ").append(formatSrtTime(s.endMs)).append('\n')
              .append(s.idText).append("\n\n");
        }
        try {
            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
            File out = new File(dir, "takarir_id_" + System.currentTimeMillis() + ".srt");
            FileOutputStream fos = new FileOutputStream(out);
            fos.write(sb.toString().getBytes(StandardCharsets.UTF_8));
            fos.close();
            Toast.makeText(this, "Disimpan ke Download: " + out.getName(), Toast.LENGTH_LONG).show();
        } catch (Exception e) {
            Toast.makeText(this, "Gagal menyimpan SRT: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void renderTranscript() {
        transcriptContainer.removeAllViews();
        for (SubtitleItem s : subtitles) {
            appendTranscriptRow(s);
        }
    }

    private void appendTranscriptRow(SubtitleItem s) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(8), dp(8), dp(8), dp(8));
        row.setBackground(makeRoundedBg("#0B1222", "#334155", 8));
        row.setOnClickListener(v -> {
            if (videoView != null && currentMediaUri != null) {
                videoView.seekTo((int) s.startMs);
                videoView.start();
            }
        });

        TextView tvTime = new TextView(this);
        tvTime.setText(formatSrtTime(s.startMs).replace(',', '.') + " → " + formatSrtTime(s.endMs).replace(',', '.'));
        tvTime.setTextColor(Color.parseColor("#38BDF8"));
        tvTime.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);

        TextView tvId = new TextView(this);
        tvId.setText(s.idText);
        tvId.setTextColor(Color.WHITE);
        tvId.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);

        row.addView(tvTime);
        row.addView(tvId);
        transcriptContainer.addView(row, matchWrapWithMargin(0, 0, 0, dp(6)));
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_PICK_MEDIA) {
            currentMediaUri = uri;
            urlInput.setText("");
            playUri(uri);
            setStatus("File lokal dimuat. Pilih file .SRT atau ketuk 'Mulai Terjemah Suara Live'.");
        } else if (requestCode == REQ_PICK_SUB) {
            setStatus("Membaca & menerjemahkan subtitle ke Bahasa Indonesia...");
            executor.execute(() -> {
                try (InputStream is = getContentResolver().openInputStream(uri)) {
                    BufferedReader br = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8));
                    StringBuilder sb = new StringBuilder();
                    String line;
                    while ((line = br.readLine()) != null) sb.append(line).append('\n');
                    List<SubtitleItem> parsed = parseSubtitleText(sb.toString());
                    if (parsed.isEmpty()) {
                        handler.post(() -> setStatus("File subtitle kosong atau format tidak dikenali."));
                    } else {
                        translateSubtitleList(parsed, false);
                    }
                } catch (Exception e) {
                    handler.post(() -> setStatus("Gagal membaca file subtitle: " + e.getMessage()));
                }
            });
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQ_AUDIO_PERM && grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startLiveSpeech();
        } else {
            Toast.makeText(this, "Izin mikrofon diperlukan untuk fitur Terjemah Suara Live.", Toast.LENGTH_SHORT).show();
        }
    }

    private void setStatus(String msg) {
        statusText.setText(msg);
    }

    private LinearLayout makeCard() {
        LinearLayout ll = new LinearLayout(this);
        ll.setOrientation(LinearLayout.VERTICAL);
        ll.setPadding(dp(14), dp(14), dp(14), dp(14));
        ll.setBackground(makeRoundedBg("#1E293B", "#334155", 14));
        return ll;
    }

    private TextView makeLabel(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextColor(Color.parseColor("#94A3B8"));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        return tv;
    }

    private Button makeButton(String text, String bgHex, String fgHex) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(Color.parseColor(fgHex));
        b.setTypeface(null, Typeface.BOLD);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        b.setBackground(makeRoundedBg(bgHex, "#334155", 10));
        b.setPadding(dp(10), dp(10), dp(10), dp(10));
        return b;
    }

    private GradientDrawable makeRoundedBg(String fillHex, String strokeHex, int radiusDp) {
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(Color.parseColor(fillHex));
        gd.setStroke(dp(1), Color.parseColor(strokeHex));
        gd.setCornerRadius(dp(radiusDp));
        return gd;
    }

    private LinearLayout.LayoutParams matchWrapWithMargin(int l, int t, int r, int b) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(l, t, r, b);
        return lp;
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(syncRunnable);
        isListeningLive = false;
        if (speechRecognizer != null) speechRecognizer.destroy();
        if (tts != null) tts.shutdown();
        executor.shutdownNow();
        super.onDestroy();
    }
}
