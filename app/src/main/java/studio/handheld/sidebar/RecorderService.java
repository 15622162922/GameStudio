package studio.handheld.sidebar;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.*;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.view.*;
import android.widget.TextView;
import org.json.JSONObject;
import java.nio.*;
import java.text.SimpleDateFormat;
import java.util.*;

/** One encoder worker owns muxer, codecs, PCM mixing and all media teardown. */
public final class RecorderService extends Service {
    public static volatile RecorderService instance;
    private final Handler main = new Handler(Looper.getMainLooper());
    private HandlerThread thread;
    private Handler work;
    private volatile boolean stopping, finished;
    private MediaProjection projection;
    private SharedCapture hub;
    private boolean detached;
    private Surface input;
    private MediaCodec video, audio;
    private AudioRecord playback, microphone;
    private MediaMuxer muxer;
    private ParcelFileDescriptor fd;
    private Uri uri;
    private int videoTrack = -1, audioTrack = -1;
    private boolean muxStarted, videoEos, audioEos, wantAudio, eosSent;
    private long originUs, audioFrames, stopAt, encodedFrames;
    private String failure = "", fileName = "", stopReason = "";
    private RecorderSession.Plan plan;
    private final ArrayDeque<Packet> pending = new ArrayDeque<>();
    private int pendingBytes;
    private TextView timer;
    private WindowManager timerManager;
    private static final int RATE = 48000, BLOCK = 480;
    private long minimumFreeBytes = 64L * 1024 * 1024;
    private final short[] pcmSystem = new short[BLOCK], pcmMic = new short[BLOCK];
    private final BroadcastReceiver screen =
            new BroadcastReceiver() {
                public void onReceive(Context c, Intent i) {
                    if (Intent.ACTION_SCREEN_OFF.equals(i.getAction())) requestStop("息屏已停止录制");
                }
            };

    private static final class Packet {
        int track;
        byte[] data;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        thread = new HandlerThread("odin-recorder-codec");
        thread.start();
        work = new Handler(thread.getLooper());
        IntentFilter filter = new IntentFilter(Intent.ACTION_SCREEN_OFF);
        if (Build.VERSION.SDK_INT >= 33)
            registerReceiver(screen, filter, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(screen, filter);
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || "stop".equals(i.getAction())) {
            requestStop("");
            return START_NOT_STICKY;
        }
        if (i.getIntExtra("epoch", -1) != RecorderSession.epoch
                || !RecorderSession.state.equals("awaiting_consent")) {
            requestStop("");
            return START_NOT_STICKY;
        }
        boolean granted =
                checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                        == PackageManager.PERMISSION_GRANTED;
        RecorderSession.audioGranted = granted;
        RecorderSession.actualSystem = granted && RecorderSession.systemAudio;
        RecorderSession.actualMic = granted && RecorderSession.mic;
        if (!granted && (RecorderSession.systemAudio || RecorderSession.mic))
            RecorderSession.audioNote = "无录音权限 · 仅录画面";
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(
                new NotificationChannel("recorder", "屏幕录制", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop =
                PendingIntent.getService(
                        this,
                        40,
                        new Intent(this, RecorderService.class).setAction("stop"),
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Notification n =
                new Notification.Builder(this, "recorder")
                        .setSmallIcon(R.drawable.ic_gamestudio_mono)
                        .setContentTitle(getString(R.string.app_name) + " · 屏幕录制")
                        .setContentText("正在录制 · 停止后保存到 Movies/Odin")
                        .setOngoing(true)
                        .addAction(new Notification.Action.Builder(null, "停止录制", stop).build())
                        .build();
        try {
            int type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION;
            if (RecorderSession.actualSystem || RecorderSession.actualMic)
                type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE;
            try {
                startForeground(40, n, type);
            } catch (SecurityException denied) {
                RecorderSession.actualSystem = RecorderSession.actualMic = false;
                RecorderSession.audioNote = "录音权限不可用 · 仅录画面";
                startForeground(40, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
            }
            work.post(() -> prepare(i));
        } catch (Exception e) {
            failure = e.toString();
            requestStop(failure);
        }
        return START_NOT_STICKY;
    }

    private void prepare(Intent grant) {
        try {
            if (stopping) {
                cleanup();
                return;
            }
            plan = RecorderSession.plan(this);
            RecorderSession.width = plan.width;
            RecorderSession.height = plan.height;
            RecorderSession.effectiveFps = plan.fps;
            RecorderSession.maxFps = plan.maxFps;
            RecorderSession.encoder = plan.name;
            hub = SharedCapture.acquire(this, grant, "recorder");
            projection = hub.projection;
            MediaFormat format = MediaFormat.createVideoFormat(plan.mime, plan.width, plan.height);
            format.setInteger(
                    MediaFormat.KEY_COLOR_FORMAT,
                    MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            format.setInteger(MediaFormat.KEY_BIT_RATE, plan.bitrate);
            format.setInteger(MediaFormat.KEY_FRAME_RATE, plan.fps);
            format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, plan.fps);
            format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0);
            video = MediaCodec.createByCodecName(plan.name);
            video.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            input = video.createInputSurface();
            input.setFrameRate(plan.fps, Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
            video.start();
            if (RecorderSession.actualSystem)
                try {
                    playback = audioRecord(true);
                    playback.startRecording();
                    if (playback.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                        throw new IllegalStateException("内音未启动");
                } catch (Exception e) {
                    release(playback);
                    playback = null;
                    RecorderSession.actualSystem = false;
                    RecorderSession.audioNote = "内音不可用：" + e.getMessage();
                }
            if (RecorderSession.actualMic)
                try {
                    microphone = audioRecord(false);
                    microphone.startRecording();
                    if (microphone.getRecordingState() != AudioRecord.RECORDSTATE_RECORDING)
                        throw new IllegalStateException("麦克风未启动");
                } catch (Exception e) {
                    release(microphone);
                    microphone = null;
                    RecorderSession.actualMic = false;
                    RecorderSession.audioNote = "麦克风不可用：" + e.getMessage();
                }
            wantAudio = playback != null || microphone != null;
            if (wantAudio) {
                MediaFormat a = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 1);
                a.setInteger(
                        MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                a.setInteger(MediaFormat.KEY_BIT_RATE, 128000);
                a.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096);
                audio = MediaCodec.createEncoderByType("audio/mp4a-latm");
                audio.configure(a, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                audio.start();
            }
            fileName =
                    "Odin_"
                            + new SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.ROOT)
                                    .format(new Date())
                            + ".mp4";
            ContentValues values = new ContentValues();
            values.put(MediaStore.Video.Media.DISPLAY_NAME, fileName);
            values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
            values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Odin");
            values.put(MediaStore.Video.Media.IS_PENDING, 1);
            uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
            if (uri == null) throw new IllegalStateException("无法创建录像文件");
            getSharedPreferences("recorder", 0)
                    .edit()
                    .putString("pending", uri.toString())
                    .commit();
            fd = getContentResolver().openFileDescriptor(uri, "rw");
            if (fd == null) throw new IllegalStateException("无法写入录像");
            muxer =
                    new MediaMuxer(
                            fd.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            originUs = System.nanoTime() / 1000;
            RecorderSession.startedAt = SystemClock.elapsedRealtime();
            hub.attachRecorder(input, plan.width, plan.height, plan.fps);
            RecorderSession.state = "recording";
            RecorderSession.status =
                    RecorderSession.audioNote.isEmpty() ? "录制中" : RecorderSession.audioNote;
            if (plan.fps < RecorderSession.fps)
                RecorderSession.status += " · 硬件上限 " + plan.fps + " FPS";
            if (plan.bitrate < RecorderSession.bitrate * 1000000)
                RecorderSession.status += " · 实际码率 " + plan.bitrate / 1000000 + " Mbps";
            RecorderSession.changed();
            main.post(tick);
            work.post(pump);
        } catch (Exception e) {
            failure = e.toString();
            stopping = true;
            cleanup();
        }
    }

    private AudioRecord audioRecord(boolean system) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) throw new SecurityException("录音权限已撤销");
        AudioFormat f =
                new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build();
        AudioRecord.Builder b =
                new AudioRecord.Builder()
                        .setAudioFormat(f)
                        .setBufferSizeInBytes(
                                Math.max(
                                        19200,
                                        AudioRecord.getMinBufferSize(
                                                        RATE,
                                                        AudioFormat.CHANNEL_IN_MONO,
                                                        AudioFormat.ENCODING_PCM_16BIT)
                                                * 4));
        if (system)
            b.setAudioPlaybackCaptureConfig(
                    new AudioPlaybackCaptureConfiguration.Builder(projection)
                            .addMatchingUsage(AudioAttributes.USAGE_GAME)
                            .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                            .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                            .build());
        else b.setAudioSource(MediaRecorder.AudioSource.MIC);
        return b.build();
    }

    private void mixInput() throws Exception {
        if (audio == null) return;
        int attempts = 0;
        long due = Math.max(0, (System.nanoTime() / 1000 - originUs) * RATE / 1000000);
        while (audioFrames + BLOCK <= due && attempts++ < 4 && !stopping) {
            int id = audio.dequeueInputBuffer(0);
            if (id < 0) return;
            Arrays.fill(pcmSystem, (short) 0);
            Arrays.fill(pcmMic, (short) 0);
            int ns = read(playback, pcmSystem), nm = read(microphone, pcmMic);
            ByteBuffer in = audio.getInputBuffer(id);
            in.clear();
            in.order(ByteOrder.LITTLE_ENDIAN);
            int ps = 0, pm = 0;
            for (int j = 0; j < BLOCK; j++) {
                ps = Math.max(ps, Math.abs((int) pcmSystem[j]));
                pm = Math.max(pm, Math.abs((int) pcmMic[j]));
                int mixed =
                        Math.round(
                                pcmSystem[j] * (RecorderSession.systemVolume / 100f)
                                        + pcmMic[j] * (RecorderSession.micGain / 100f));
                in.putShort((short) Math.max(-32768, Math.min(32767, mixed)));
            }
            RecorderSession.systemPeak = ps / 32768.0;
            RecorderSession.micPeak = pm / 32768.0;
            audio.queueInputBuffer(id, 0, BLOCK * 2, originUs + audioFrames * 1000000 / RATE, 0);
            audioFrames += BLOCK;
        }
    }

    private int read(AudioRecord source, short[] out) {
        if (source == null) return 0;
        int at = 0;
        while (at < out.length) {
            int n = source.read(out, at, out.length - at, AudioRecord.READ_NON_BLOCKING);
            if (n < 0) throw new IllegalStateException("音频采集已中断 (" + n + ")");
            if (n == 0) break;
            at += n;
        }
        return at;
    }

    private final Runnable pump =
            new Runnable() {
                public void run() {
                    if (finished) return;
                    try {
                        if (stopping) {
                            if (!eosSent) {
                                eosSent = true;
                                stopAt = SystemClock.elapsedRealtime();
                                if (hub != null) {
                                    hub.detach("recorder");
                                    detached = true;
                                }
                                if (video != null) video.signalEndOfInputStream();
                                release(playback);
                                release(microphone);
                                playback = microphone = null;
                            }
                            if (audio != null && !audioEos) {
                                int id = audio.dequeueInputBuffer(0);
                                if (id >= 0) {
                                    audio.queueInputBuffer(
                                            id,
                                            0,
                                            0,
                                            originUs + audioFrames * 1000000 / RATE,
                                            MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                    audioEos = true;
                                }
                            }
                        } else mixInput();
                        drain(video, true);
                        if (audio != null) drain(audio, false);
                        if (stopping
                                && (videoEos && (!wantAudio || audioOutputEos)
                                        || SystemClock.elapsedRealtime() - stopAt > 2500)) {
                            cleanup();
                            return;
                        }
                        work.postDelayed(this, 5);
                    } catch (Exception e) {
                        failure = e.toString();
                        stopping = true;
                        cleanup();
                    }
                }
            };
    private boolean audioOutputEos;

    private void drain(MediaCodec c, boolean isVideo) throws Exception {
        if (c == null) return;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        for (int count = 0; count < 64; count++) {
            int id = c.dequeueOutputBuffer(info, 0);
            if (id == MediaCodec.INFO_TRY_AGAIN_LATER) return;
            if (id == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                int track = muxer.addTrack(c.getOutputFormat());
                if (isVideo) videoTrack = track;
                else audioTrack = track;
                startMuxer();
                continue;
            }
            if (id < 0) continue;
            if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                ByteBuffer buffer = c.getOutputBuffer(id);
                buffer.position(info.offset);
                buffer.limit(info.offset + info.size);
                Packet packet = new Packet();
                packet.track = isVideo ? videoTrack : audioTrack;
                packet.data = new byte[info.size];
                buffer.get(packet.data);
                packet.info.set(
                        0, info.size, Math.max(0, info.presentationTimeUs - originUs), info.flags);
                if (muxStarted) write(packet);
                else {
                    pending.add(packet);
                    pendingBytes += info.size;
                    if (pendingBytes > 16 * 1024 * 1024)
                        throw new IllegalStateException("编码轨道初始化超时");
                }
                if (isVideo) {
                    encodedFrames++;
                    RecorderSession.videoFrames = encodedFrames;
                }
            }
            if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                if (isVideo) videoEos = true;
                else audioOutputEos = true;
            }
            c.releaseOutputBuffer(id, false);
        }
    }

    private void startMuxer() {
        if (!muxStarted && videoTrack >= 0 && (!wantAudio || audioTrack >= 0)) {
            muxer.start();
            muxStarted = true;
            while (!pending.isEmpty()) write(pending.remove());
            pendingBytes = 0;
        }
    }

    private void write(Packet p) {
        muxer.writeSampleData(p.track, ByteBuffer.wrap(p.data), p.info);
    }

    public void requestStop(String reason) {
        if (finished) return;
        if (!reason.isEmpty()) {
            stopReason = reason;
            RecorderSession.status = reason;
        }
        stopping = true;
        RecorderSession.state = "stopping";
        RecorderSession.changed();
        main.post(this::removeTimer);
        if (work != null) work.post(pump);
    }

    private void cleanup() {
        if (finished) return;
        finished = true;
        main.removeCallbacks(tick);
        main.post(this::removeTimer);
        if (hub != null && !detached) hub.detach("recorder");
        release(playback);
        release(microphone);
        playback = microphone = null;
        if (hub != null) {
            hub.release("recorder");
            hub = null;
        }
        projection = null;
        for (MediaCodec c : new MediaCodec[] {video, audio})
            if (c != null) {
                try {
                    c.stop();
                } catch (Exception ignored) {
                }
                try {
                    c.release();
                } catch (Exception ignored) {
                }
            }
        video = audio = null;
        if (input != null) {
            input.release();
            input = null;
        }
        boolean valid = muxStarted && encodedFrames > 0;
        try {
            if (muxer != null) {
                if (muxStarted) muxer.stop();
            }
        } catch (Exception e) {
            valid = false;
            failure = "录像封装失败：" + e.getMessage();
        } finally {
            if (muxer != null) muxer.release();
            muxer = null;
        }
        if (uri != null) {
            try {
                if (valid) {
                    MediaMetadataRetriever metadata = new MediaMetadataRetriever();
                    metadata.setDataSource(fd.getFileDescriptor());
                    long duration =
                            Long.parseLong(
                                    metadata.extractMetadata(
                                            MediaMetadataRetriever.METADATA_KEY_DURATION));
                    metadata.release();
                    long size = fd.getStatSize();
                    ContentValues v = new ContentValues();
                    v.put(MediaStore.Video.Media.IS_PENDING, 0);
                    v.put(MediaStore.Video.Media.DURATION, duration);
                    v.put(MediaStore.Video.Media.WIDTH, plan.width);
                    v.put(MediaStore.Video.Media.HEIGHT, plan.height);
                    getContentResolver().update(uri, v, null, null);
                    try (android.database.Cursor row =
                            getContentResolver()
                                    .query(uri, new String[] {"_size"}, null, null, null)) {
                        if (row != null && row.moveToFirst()) size = row.getLong(0);
                    }
                    RecorderSession.lastFile =
                            new JSONObject()
                                    .put("uri", uri.toString())
                                    .put("name", fileName)
                                    .put("durationMs", duration)
                                    .put("width", plan.width)
                                    .put("height", plan.height)
                                    .put("sizeBytes", size >= 0 ? size : JSONObject.NULL)
                                    .put("videoMime", plan.mime)
                                    .put("fps", plan.fps)
                                    .put("bitrateMbps", plan.bitrate / 1000000.0)
                                    .put("hasAudio", wantAudio);
                } else getContentResolver().delete(uri, null, null);
            } catch (Exception e) {
                failure = "录像保存失败：" + e.getMessage();
                try {
                    getContentResolver().delete(uri, null, null);
                } catch (Exception ignored) {
                }
            }
        }
        try {
            if (fd != null) fd.close();
        } catch (Exception ignored) {
        }
        fd = null;
        getSharedPreferences("recorder", 0).edit().remove("pending").commit();
        RecorderSession.refreshFiles();
        RecorderSession.elapsedMs =
                RecorderSession.startedAt > 0
                        ? SystemClock.elapsedRealtime() - RecorderSession.startedAt
                        : 0;
        instance = null;
        if (failure.isEmpty()) {
            RecorderSession.state = "idle";
            RecorderSession.status =
                    valid
                            ? "已保存至 Movies/Odin" + (stopReason.isEmpty() ? "" : " · " + stopReason)
                            : "已取消录制";
        } else RecorderSession.fail(failure);
        RecorderSession.actualSystem = RecorderSession.actualMic = false;
        RecorderSession.changed();
        main.post(
                () -> {
                    stopForeground(STOP_FOREGROUND_REMOVE);
                    stopSelf();
                });
        thread.quitSafely();
    }

    private static void release(AudioRecord a) {
        if (a == null) return;
        try {
            a.stop();
        } catch (Exception ignored) {
        }
        try {
            a.release();
        } catch (Exception ignored) {
        }
    }

    private final Runnable tick =
            new Runnable() {
                public void run() {
                    if (finished) return;
                    if (!stopping) {
                        long free =
                                new StatFs(
                                                Environment.getExternalStorageDirectory()
                                                        .getAbsolutePath())
                                        .getAvailableBytes();
                        if (free < minimumFreeBytes) requestStop("存储不足，已停止录制");
                        else {
                            updateTimer();
                            RecorderSession.changed();
                        }
                    }
                    main.postDelayed(this, 500);
                }
            };

    private void updateTimer() {
        if (!RecorderSession.floating
                || !RecorderSession.recording()
                || SidebarService.instance == null) {
            removeTimer();
            return;
        }
        try {
            if (timer == null) {
                Context c = SidebarService.instance;
                timerManager = c.getSystemService(WindowManager.class);
                timer = new TextView(c);
                timer.setTextColor(Color.rgb(242, 247, 250));
                timer.setTextSize(12);
                timer.setTypeface(
                        android.graphics.Typeface.create(
                                "sans-serif-medium", android.graphics.Typeface.NORMAL));
                float density = getResources().getDisplayMetrics().density;
                int pad = (int) (8 * density);
                timer.setPadding(pad, pad / 2, pad, pad / 2);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(0xe8101822);
                bg.setCornerRadius(8 * density);
                bg.setStroke(1, 0x6680dcf9);
                timer.setBackground(bg);
                WindowManager.LayoutParams p =
                        new WindowManager.LayoutParams(
                                -2,
                                -2,
                                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                                PixelFormat.TRANSLUCENT);
                p.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
                p.y = (int) (44 * density);
                p.setTitle("Odin Recorder Timer");
                timerManager.addView(timer, p);
            }
            long seconds = (SystemClock.elapsedRealtime() - RecorderSession.startedAt) / 1000;
            android.text.SpannableString label =
                    new android.text.SpannableString(
                            String.format(
                                    Locale.ROOT, "● REC %02d:%02d", seconds / 60, seconds % 60));
            label.setSpan(new android.text.style.ForegroundColorSpan(0xfff87171), 0, 1, 0);
            timer.setText(label);
        } catch (Exception e) {
            removeTimer();
        }
    }

    private void removeTimer() {
        if (timer != null) {
            try {
                timerManager.removeViewImmediate(timer);
            } catch (Exception ignored) {
            }
            timer = null;
        }
    }

    @Override
    public void onTaskRemoved(Intent root) {
        requestStop("应用已退出");
    }

    @Override
    public void onDestroy() {
        try {
            unregisterReceiver(screen);
        } catch (Exception ignored) {
        }
        removeTimer();
        requestStop("服务已结束");
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }
}
