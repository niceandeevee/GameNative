package com.winlator.alsaserver;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRouting;
import android.media.AudioTrack;
import android.os.SystemClock;
import android.util.Log;

import com.winlator.container.Container;
import com.winlator.core.KeyValueSet;
import com.winlator.math.Mathf;
import com.winlator.sysvshm.SysVSharedMemory;
import com.winlator.xenvironment.ImageFs;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.locks.LockSupport;

public class ALSAClient {
    private static short framesPerBuffer = 256;
    private int bufferCapacity;
    private int bufferSize;
    private byte frameBytes;
    protected final Options options;
    private int position;
    private ByteBuffer sharedBuffer;
    private DataType dataType = DataType.U8;
    private AudioTrack audioTrack = null;
    private byte channels = 2;
    private int sampleRate = 0;
    private short previousUnderrunCount = 0;
    private String containerVariant = null;

    /*
     * When Android's audio server dies (it restarts under heavy load), AudioTrack quietly reconnects
     * ("restoreTrack_l: dead IAudioTrack") and keeps accepting writes, but on some devices the
     * restored track plays silence for the rest of the session. The reconnect shows up as a routing
     * change, so a routing change after the track has settled marks it for a rebuild, which the
     * writer thread does before its next write. A headphone or speaker switch also rebuilds the
     * track; that only costs a few milliseconds of audio.
     */
    private static final long ROUTING_SETTLE_MS = 1000;
    /*
     * Writes never block for long. A blocking AudioTrack.write waits forever if Android's audio
     * server stalls, and the guest's audio thread waits on that write, which can freeze the whole
     * game. Instead the writer polls with non-blocking writes and gives up after STALL_MS without
     * progress: a playing track is then rebuilt, and the chunk counts as played so the guest's
     * position keeps moving.
     */
    private static final long STALL_MS = 1000;
    private static final long MIN_WAIT_NANOS = 1_000_000L;
    private static final long MAX_WAIT_NANOS = 20_000_000L;
    private volatile boolean rebuildTrack = false;
    // Whether the guest wants the stream playing (prepare/start) rather than paused or stopped. Android 17
    // ignores play() from an app in the background without an error, so a track built or started then (a
    // routing change, a game starting its sound behind another app) stayed paused for good: the writes
    // below drop data while a track isn't playing. They call play() again until the track plays.
    private volatile boolean wantPlaying = false;
    private long lastPlayRetryAt = 0;
    private static final long PLAY_RETRY_MS = 500;
    private volatile long trackBuiltAt = 0;
    private final AudioRouting.OnRoutingChangedListener routingListener = router -> {
        if (SystemClock.elapsedRealtime() - trackBuiltAt > ROUTING_SETTLE_MS) rebuildTrack = true;
    };

    public enum DataType {
        U8(1),
        S16LE(2),
        S16BE(2),
        FLOATLE(4),
        FLOATBE(4);

        public final byte byteCount;

        DataType(int byteCount) {
            this.byteCount = (byte) byteCount;
        }
    }

    public static class Options {
        public short latencyMillis = 40;
        // AudioTrack.PERFORMANCE_MODE_LOW_LATENCY: the fast mixer path, lower and steadier latency.
        // increaseBufferSizeIfUnderrunOccurs still grows the buffer if a device can't keep up.
        public byte performanceMode = 1;
        public float volume = 1.0f;

        public static Options fromKeyValueSet(KeyValueSet config) {
            Options options;
            if (config == null || config.isEmpty()) {
                return new Options();
            }
            options = new Options();
            switch (config.get("performanceMode")) {
                case "0":
                    options.performanceMode = (byte) 0;
                    break;
                case "1":
                    options.performanceMode = (byte) 1;
                    break;
                case "2":
                    options.performanceMode = (byte) 2;
                    break;
            }
            options.volume = config.getFloat("volume", 1.0f);
            options.latencyMillis = (short) config.getInt("latencyMillis", 40);
            return options;
        }
    }

    public ALSAClient(Options options, String containerVariant) {
        this.options = options;
        this.containerVariant = containerVariant;
    }

    public void release() {
        ByteBuffer byteBuffer = this.sharedBuffer;
        if (byteBuffer != null) {
            SysVSharedMemory.unmapSHMSegment(byteBuffer, byteBuffer.capacity());
            this.sharedBuffer = null;
        }
        releaseTrack();
    }

    private void releaseTrack() {
        AudioTrack audioTrack = this.audioTrack;
        if (audioTrack != null) {
            audioTrack.removeOnRoutingChangedListener(routingListener);
            audioTrack.pause();
            audioTrack.flush();
            audioTrack.release();
            this.audioTrack = null;
        }
    }

    public static int getPCMEncoding(DataType dataType) {
        switch (dataType) {
            case U8:
                return 3;  // AudioFormat.ENCODING_PCM_8BIT
            case S16LE:
            case S16BE:
                return 2;  // AudioFormat.ENCODING_PCM_16BIT
            case FLOATLE:
            case FLOATBE:
                return 4;  // AudioFormat.ENCODING_PCM_FLOAT
            default:
                return 1;  // AudioFormat.ENCODING_DEFAULT
        }
    }

    /**
     * Map channel count → channel mask.
     * 1 channel → MONO, 2 + channels → STEREO (or wider).
     */
    public static int getChannelConfig(int channels) {
        return (channels <= 1) ? 4   // AudioFormat.CHANNEL_OUT_MONO
                : 12; // AudioFormat.CHANNEL_OUT_STEREO | FRONT_LEFT/RIGHT
    }

    public void prepare() {
        this.position = 0;
        this.previousUnderrunCount = (short) 0;
        this.frameBytes = (byte) (this.channels * this.dataType.byteCount);
        release();
        if (isValidBufferSize()) buildTrack();
        wantPlaying = true;
    }

    private void buildTrack() {
        AudioFormat format = new AudioFormat.Builder().setEncoding(getPCMEncoding(this.dataType)).setSampleRate(this.sampleRate).setChannelMask(getChannelConfig(this.channels)).build();
        // USAGE_GAME tells Android this is game audio (the default is USAGE_MEDIA). The content type stays
        // CONTENT_TYPE_UNKNOWN, the builder's default, so the output routing and effects do not change.
        AudioAttributes attributes = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).build();
        AudioTrack build = new AudioTrack.Builder().setAudioAttributes(attributes).setPerformanceMode(this.options.performanceMode).setAudioFormat(format).setBufferSizeInBytes(getBufferSizeInBytes()).build();
        this.rebuildTrack = false;
        this.trackBuiltAt = SystemClock.elapsedRealtime();
        this.audioTrack = build;
        this.bufferCapacity = build.getBufferCapacityInFrames();
        float f = this.options.volume;
        if (f != 1.0f) {
            build.setVolume(f);
        }
        build.addOnRoutingChangedListener(routingListener, null);
        try {
            build.play();
        } catch (IllegalStateException e) {
            // A track that failed to initialise: the writer rebuilds it before its next write.
            this.rebuildTrack = true;
        }
    }

    /**
     * Asks the writer thread to replace the track before its next write, keeping the stream position
     * and the guest's play state. Called when the app comes back from the background: a track that
     * Android kept paused or silent while the app was away is replaced while the app is in front.
     */
    public void requestRebuild() {
        if (this.audioTrack != null) this.rebuildTrack = true;
    }

    /** Replaces a track whose output was rerouted or restored, keeping the stream position. */
    private void rebuildTrackIfNeeded() {
        if (!rebuildTrack || this.audioTrack == null) return;
        Log.w("ALSAClient", "Audio output was rerouted or restored; rebuilding the track");
        boolean playing = this.audioTrack.getPlayState() == AudioTrack.PLAYSTATE_PLAYING;
        releaseTrack();
        this.previousUnderrunCount = 0;
        try {
            buildTrack();
            if (!playing && !wantPlaying) this.audioTrack.pause();
        } catch (Exception e) {
            Log.e("ALSAClient", "Could not rebuild the audio track", e);
            this.audioTrack = null;
        }
    }

    public void start() {
        wantPlaying = true;
        AudioTrack audioTrack = this.audioTrack;
        if (audioTrack != null && audioTrack.getPlayState() != 3) {
            try {
                audioTrack.play();
            } catch (IllegalStateException e) {
                this.rebuildTrack = true;
            }
        }
    }

    public void stop() {
        wantPlaying = false;
        AudioTrack audioTrack = this.audioTrack;
        if (audioTrack != null) {
            // The client's poll thread may release the track at the same moment (peer hung up).
            try {
                audioTrack.stop();
                audioTrack.flush();
            } catch (IllegalStateException e) {
            }
        }
    }

    public void pause() {
        wantPlaying = false;
        AudioTrack audioTrack = this.audioTrack;
        if (audioTrack != null) {
            try {
                audioTrack.pause();
            } catch (IllegalStateException e) {
            }
        }
    }

    public void drain() {
        AudioTrack audioTrack = this.audioTrack;
        if (audioTrack != null) {
            audioTrack.flush();
        }
    }

    public void writeDataToTrack(ByteBuffer data) {
        DataType dataType = this.dataType;
        if (dataType == DataType.S16LE || dataType == DataType.FLOATLE) {
            data.order(ByteOrder.LITTLE_ENDIAN);
        } else if (dataType == DataType.S16BE || dataType == DataType.FLOATBE) {
            data.order(ByteOrder.BIG_ENDIAN);
        }
        rebuildTrackIfNeeded();
        AudioTrack track = this.audioTrack;
        if (track != null && wantPlaying && track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
            long now = SystemClock.elapsedRealtime();
            if (now - lastPlayRetryAt >= PLAY_RETRY_MS) {
                lastPlayRetryAt = now;
                try {
                    track.play();
                } catch (IllegalStateException e) {
                    this.rebuildTrack = true;
                }
            }
        }
        if (track != null) {
            data.position(0);
            long stalledSince = 0;
            while (data.position() != data.limit()) {
                int bytesWritten;
                try {
                    bytesWritten = track.write(data, data.remaining(), AudioTrack.WRITE_NON_BLOCKING);
                } catch (Exception e) {
                    break;
                }
                if (bytesWritten < 0) {
                    // ERROR_DEAD_OBJECT and friends: replace the track before the next write.
                    Log.w("ALSAClient", "Audio write failed (" + bytesWritten + "); rebuilding the track");
                    this.rebuildTrack = true;
                    data.position(data.limit());
                    break;
                }
                if (bytesWritten > 0) {
                    stalledSince = 0;
                    increaseBufferSizeIfUnderrunOccurs();
                    continue;
                }
                // Buffer full: wait for room, but not forever.
                if (track.getPlayState() != AudioTrack.PLAYSTATE_PLAYING) {
                    data.position(data.limit()); // paused or stopped: drop the chunk rather than wait
                    break;
                }
                long now = SystemClock.elapsedRealtime();
                if (stalledSince == 0) {
                    stalledSince = now;
                } else if (now - stalledSince > STALL_MS) {
                    Log.w("ALSAClient", "Audio output stopped accepting data; rebuilding the track");
                    this.rebuildTrack = true;
                    data.position(data.limit());
                    break;
                }
                // Sleep about as long as the rest of the chunk takes to play, so a full buffer costs
                // one wake-up per write, much like a blocking write.
                long frames = data.remaining() / Math.max(1, this.frameBytes);
                long waitNanos = this.sampleRate > 0 ? frames * 1_000_000_000L / this.sampleRate : MIN_WAIT_NANOS;
                LockSupport.parkNanos(Math.max(MIN_WAIT_NANOS, Math.min(MAX_WAIT_NANOS, waitNanos)));
            }
            this.position += data.position();
            data.rewind();
        }
    }

    private void increaseBufferSizeIfUnderrunOccurs() {
        int i;
        int underrunCount = this.audioTrack.getUnderrunCount();
        if (underrunCount > this.previousUnderrunCount && (i = this.bufferSize) < this.bufferCapacity) {
            this.previousUnderrunCount = (short) underrunCount;
            int i2 = i + framesPerBuffer;
            this.bufferSize = i2;
            this.audioTrack.setBufferSizeInFrames(i2);
        }
    }

    public int pointer() {
        if (this.audioTrack != null) {
            return this.position / this.frameBytes;
        }
        return 0;
    }

    public void setDataType(DataType dataType) {
        this.dataType = dataType;
    }

    public void setContainerVariant(String containerVariant) {
        this.containerVariant = containerVariant;
    }

    public String getContainerVariant() {
        return containerVariant;
    }

    public void setChannels(int channels) {
        this.channels = (byte) channels;
    }

    public void setSampleRate(int sampleRate) {
        this.sampleRate = sampleRate;
    }

    public void setBufferSize(int bufferSize) {
        this.bufferSize = bufferSize;
    }

    public ByteBuffer getSharedBuffer() {
        return this.sharedBuffer;
    }

    public void setSharedBuffer(ByteBuffer sharedBuffer) {
        this.sharedBuffer = sharedBuffer != null ? sharedBuffer.order(ByteOrder.LITTLE_ENDIAN) : null;
    }

    public int getBufferSizeInBytes() {
        return this.bufferSize * this.frameBytes;
    }

    public static int latencyMillisToBufferSize(int latencyMillis, int channels, DataType dataType, int sampleRate) {
        byte frameBytes = (byte) (dataType.byteCount * channels);
        int bufferSize = (int) Mathf.roundTo((latencyMillis * sampleRate) / 1000.0f, framesPerBuffer, false);
        return bufferSize * frameBytes;
    }

    private boolean isValidBufferSize() {
        int i = this.bufferSize;
        return i % this.frameBytes == 0 && i > 0;
    }

    public static void assignFramesPerBuffer(Context context) {
        try {
            AudioManager am = (AudioManager) context.getSystemService("audio");
            String framesPerBufferStr = am.getProperty("android.media.property.OUTPUT_FRAMES_PER_BUFFER");
            short parseShort = Short.parseShort(framesPerBufferStr);
            framesPerBuffer = parseShort;
            if (parseShort == 0) {
                framesPerBuffer = (short) 256;
            }
        } catch (Exception e) {
            framesPerBuffer = (short) 256;
        }
    }
}
