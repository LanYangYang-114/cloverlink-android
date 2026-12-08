package top.lyyweb.cloverlink;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaMetadata;
import android.media.MediaMetadataRetriever;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import java.net.URI;
import java.util.Collections;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.json.JSONObject;

/** Confined to the main looper. Network media goes through Android's platform player. */
final class Player {
    private final Context context;
    private final AudioManager audio;
    private final MediaSession session;
    private final Runnable typeChanged;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable preparationTimeout = () -> fail(R.string.error_media_timeout);
    // Tag extraction is optional and may block on older Android versions. Never block playback
    // or accumulate requests: at most one in flight and one pending for the current track.
    private final ThreadPoolExecutor metadata = new ThreadPoolExecutor(1, 1, 15, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(1), job -> new Thread(job, "CloverLink-audio-tags"),
            new ThreadPoolExecutor.DiscardOldestPolicy());
    private final AudioManager.OnAudioFocusChangeListener focus = change -> {
        if (change < 0) pause();
    };
    private MediaPlayer player;
    private boolean ready, preparing, playing, focusHeld, muted;
    private String title = "", error = "";

    Player(Context context, Runnable typeChanged) {
        this.context = context;
        this.typeChanged = typeChanged;
        metadata.allowCoreThreadTimeOut(true);
        audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        session = new MediaSession(context, "CloverLink");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onStop() { stop(); }
            @Override public void onSeekTo(long pos) { seek(pos / 1000.0); }
        }, handler);
        updateSession();
    }
    boolean active() { return preparing || playing; }
    private void updateSession() {
        session.setActive(player != null);
        session.setMetadata(player == null ? null : new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, duration()).build());
        session.setPlaybackState(new PlaybackState.Builder().setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE
                | PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_STOP | (duration() > 0 ? PlaybackState.ACTION_SEEK_TO : 0))
                .setState(playing ? PlaybackState.STATE_PLAYING : preparing ? PlaybackState.STATE_BUFFERING : ready ? PlaybackState.STATE_PAUSED
                        : PlaybackState.STATE_STOPPED, position(), playing ? 1f : 0f).build());
    }
    static URI httpUrl(String value) {
        if (value == null || value.length() > 4096) return null;
        try {
            URI u = new URI(value);
            return ("https".equalsIgnoreCase(u.getScheme()) || "http".equalsIgnoreCase(u.getScheme()))
                    && u.getHost() != null && u.getRawUserInfo() == null ? u : null;
        } catch (Exception e) { return null; }
    }
    void play(String url) {
        URI uri = httpUrl(url);
        if (uri == null) { error = context.getString(R.string.error_media_url); return; }
        releaseMedia();
        error = "";
        String path = uri.getPath();
        String fallback = path == null ? "" : path.substring(path.lastIndexOf('/') + 1);
        title = shortened(fallback.isEmpty() ? uri.getHost() : fallback);
        preparing = true;
        try {
            typeChanged.run();
            MediaPlayer next = new MediaPlayer();
            player = next;
            next.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build());
            next.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK);
            applyMute();
            next.setOnPreparedListener(mp -> {
                if (mp != player) return;
                handler.removeCallbacks(preparationTimeout);
                try {
                    if (!isAudioOnly(mp)) { fail(R.string.error_audio_only); return; }
                } catch (RuntimeException ex) { fail(R.string.error_media_open); return; }
                preparing = false;
                ready = true;
                resume();
                if (mp == player) readTitle(mp, url);
            });
            next.setOnVideoSizeChangedListener((mp, width, height) -> {
                if (mp == player && width > 0 && height > 0) fail(R.string.error_audio_only);
            });
            next.setOnCompletionListener(mp -> { if (mp == player) stop(); });
            next.setOnErrorListener((mp, what, extra) -> {
                if (mp == player) fail(R.string.error_android_playback, what, extra);
                return true;
            });
            next.setOnSeekCompleteListener(mp -> { if (mp == player) updateSession(); });
            next.setDataSource(url);
            next.prepareAsync();
            handler.postDelayed(preparationTimeout, 25000);
            updateSession();
        } catch (Exception e) { fail(R.string.error_media_open); }
    }
    private static boolean isAudioOnly(MediaPlayer source) {
        if (source.getVideoWidth() > 0 || source.getVideoHeight() > 0) return false;
        boolean audioTrack = false;
        for (MediaPlayer.TrackInfo track : source.getTrackInfo()) {
            if (track.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_VIDEO) return false;
            if (track.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO) audioTrack = true;
        }
        return audioTrack;
    }
    private void readTitle(MediaPlayer source, String url) {
        metadata.execute(() -> {
            MediaMetadataRetriever reader = null;
            String tag = null;
            try {
                reader = new MediaMetadataRetriever();
                reader.setDataSource(url, Collections.emptyMap());
                tag = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE);
            } catch (RuntimeException ignored) {
                // Files without supported tags and non-seekable streams keep the URL fallback.
            } finally {
                if (reader != null) try { reader.release(); } catch (Exception ignored) {}
            }
            if (tag == null || tag.trim().isEmpty()) return;
            String trackTitle = shortened(tag.trim());
            handler.post(() -> {
                if (player != source) return;
                title = trackTitle;
                updateSession();
            });
        });
    }
    void resume() {
        if (!ready || playing) return;
        try {
            // Android 15+ requires an active mediaPlayback FGS before requesting focus.
            playing = true;
            typeChanged.run();
            focusHeld = audio.requestAudioFocus(focus, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
                    == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
            if (!focusHeld) {
                playing = false;
                error = context.getString(R.string.error_audio_focus);
                typeChanged.run();
            } else {
                player.start();
                error = "";
            }
            updateSession();
        } catch (RuntimeException e) { fail(R.string.error_media_start); }
    }
    void pause() {
        if (preparing) { stop(); return; }
        if (!ready || !playing) return;
        try { player.pause(); } catch (RuntimeException e) { fail(R.string.error_media_pause); return; }
        playing = false;
        abandonFocus();
        updateSession();
        typeChanged.run();
    }
    void toggle() { if (playing) pause(); else resume(); }
    void volumeStep(int direction) {
        int target = Math.max(0, Math.min(maxVolume(), audio.getStreamVolume(AudioManager.STREAM_MUSIC) + direction));
        volume((double) target / maxVolume());
    }
    void seek(double seconds) {
        int end = duration();
        if (end <= 0 || Double.isNaN(seconds) || Double.isInfinite(seconds)) return;
        try { player.seekTo((int) Math.min(end, Math.max(0, seconds * 1000))); }
        catch (RuntimeException ex) { error = context.getString(R.string.error_media_seek); }
    }
    void volume(double fraction) {
        if (fraction < 0 || fraction > 1 || Double.isNaN(fraction)) return;
        try { audio.setStreamVolume(AudioManager.STREAM_MUSIC, (int) Math.round(fraction * maxVolume()), 0); }
        catch (RuntimeException ex) { error = context.getString(R.string.error_volume); }
    }
    void mute(boolean value) { muted = value; applyMute(); }
    private int maxVolume() { return Math.max(1, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)); }
    private void applyMute() { if (player != null) player.setVolume(muted ? 0f : 1f, muted ? 0f : 1f); }
    private void abandonFocus() { if (focusHeld) { audio.abandonAudioFocus(focus); focusHeld = false; } }
    private void releaseMedia() {
        handler.removeCallbacks(preparationTimeout);
        preparing = playing = ready = false;
        MediaPlayer old = player;
        player = null;
        if (old != null) old.release();
        abandonFocus();
        metadata.getQueue().clear();
        title = "";
    }
    void stop() { releaseMedia(); error = ""; updateSession(); typeChanged.run(); }
    private void fail(int detail, Object... args) { releaseMedia(); error = context.getString(detail, args); updateSession(); typeChanged.run(); }
    void close() { releaseMedia(); metadata.shutdownNow(); session.release(); }
    private int position() {
        try { return ready ? Math.max(0, player.getCurrentPosition()) : 0; }
        catch (RuntimeException e) { return 0; }
    }
    private int duration() {
        try { return ready ? Math.max(0, player.getDuration()) : 0; }
        catch (RuntimeException e) { return 0; }
    }
    JSONObject state() {
        return State.obj("state", playing ? "playing" : preparing ? "buffering" : ready ? "paused" : "idle",
                "duration", duration() / 1000,
                "volume", (double) audio.getStreamVolume(AudioManager.STREAM_MUSIC) / maxVolume(),
                "muted", muted, "title", title, "error", error);
    }
    private String shortened(String s) { return s.length() <= 200 ? s : s.substring(0, 200); }
}
