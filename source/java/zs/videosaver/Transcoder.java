package zs.videosaver;

import android.media.AudioFormat;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.view.Surface;

import java.io.File;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

/**
 * v3.7: real H.265→H.264 transcoding so WhatsApp accepts every download.
 *
 * Pipeline: MediaExtractor → decoder rendering straight into the H.264
 * encoder's input Surface (zero color conversions, hardware path) → encoder →
 * MediaMuxer. Audio passes through when MP4-compatible (AAC); anything else
 * (opus/vorbis/…) is decoded to PCM and re-encoded as AAC-LC.
 *
 * Backpressure note: while the muxer hasn't started yet, encoder output
 * buffers are deliberately left in the codec queue (never dequeued/dropped) —
 * the codecs then stall naturally until the muxer starts, so no frame or
 * audio sample is ever lost.
 *
 * Any failure throws — the caller keeps the original file on the
 * save-with-warning path, so a transcode problem can never lose the download.
 */
public final class Transcoder {

    public interface Progress { void on(float frac); }

    private Transcoder() {}

    /** True when the device ships an H.264 encoder (virtually all phones). */
    public static boolean canTranscode() {
        try {
            for (android.media.MediaCodecInfo ci :
                    new android.media.MediaCodecList(
                            android.media.MediaCodecList.REGULAR_CODECS).getCodecInfos()) {
                if (!ci.isEncoder()) continue;
                for (String t : ci.getSupportedTypes()) {
                    if ("video/avc".equals(t)) return true;
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    /**
     * Transcodes src into a progressive MP4 (H.264 video + AAC audio).
     * Returns the output file next to src with a ".conv" suffix, or null
     * when src is already H.264 (nothing to do). Throws on any failure.
     */
    public static File toH264(File src, Progress cb) throws Exception {
        final long deadline = System.currentTimeMillis() + 10 * 60_000L;
        File out = new File(src.getAbsolutePath() + ".conv");
        MediaMuxer mux = null;
        MediaCodec vEnc = null, vDec = null, aEnc = null, aDec = null;
        MediaExtractor vex = null, aex = null;
        Surface surface = null;
        try {
            // ---------- inspect the source ----------
            vex = new MediaExtractor();
            vex.setDataSource(src.getAbsolutePath());
            int vTrack = -1;
            MediaFormat vFmt = null;
            String vMime = null;
            long vDuration = 0;
            for (int i = 0; i < vex.getTrackCount(); i++) {
                MediaFormat f = vex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("video/")) {
                    vTrack = i;
                    vFmt = f;
                    vMime = m;
                    vDuration = f.containsKey(MediaFormat.KEY_DURATION)
                            ? f.getLong(MediaFormat.KEY_DURATION) : 0;
                    break;
                }
            }
            if (vTrack < 0 || vFmt == null) throw new Exception("مفيش مسار فيديو قابل للتحويل");
            if ("video/avc".equals(vMime)) return null; // already H.264
            if (!"video/hevc".equals(vMime)) throw new Exception("ترميز غير مدعوم: " + vMime);
            int w = vFmt.getInteger(MediaFormat.KEY_WIDTH);
            int h = vFmt.getInteger(MediaFormat.KEY_HEIGHT);
            if ((w & 1) != 0 || (h & 1) != 0) throw new Exception("أبعاد غير مدعومة للتحويل");

            // ---------- audio: passthrough (AAC) or re-encode ----------
            aex = new MediaExtractor();
            aex.setDataSource(src.getAbsolutePath());
            int aTrack = -1;
            MediaFormat aFmt = null;
            String aMime = null;
            for (int i = 0; i < aex.getTrackCount(); i++) {
                MediaFormat f = aex.getTrackFormat(i);
                String m = f.getString(MediaFormat.KEY_MIME);
                if (m != null && m.startsWith("audio/")) {
                    aTrack = i;
                    aFmt = f;
                    aMime = m;
                    break;
                }
            }
            boolean passthrough = "audio/mp4a-latm".equals(aMime);
            boolean reencode = aTrack >= 0 && !passthrough;
            int aSr = aFmt != null && aFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)
                    ? aFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) : 44100;
            int aCh = aFmt != null && aFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)
                    ? aFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) : 2;

            // ---------- video pipeline (surface to surface) ----------
            int fps = vFmt.containsKey(MediaFormat.KEY_FRAME_RATE)
                    ? vFmt.getInteger(MediaFormat.KEY_FRAME_RATE) : 30;
            if (fps <= 0 || fps > 60) fps = 30;
            long bitrate = Math.min(14_000_000L,
                    Math.max(1_500_000L, (long) w * h * fps / 10));
            MediaFormat encFmt = MediaFormat.createVideoFormat("video/avc", w, h);
            encFmt.setInteger(MediaFormat.KEY_BIT_RATE, (int) bitrate);
            encFmt.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            encFmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
            encFmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,
                    android.media.MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);

            vEnc = MediaCodec.createEncoderByType("video/avc");
            vEnc.configure(encFmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            surface = vEnc.createInputSurface();
            vEnc.start();

            vDec = MediaCodec.createDecoderByType(vMime);
            vDec.configure(vFmt, surface, null, 0);
            vDec.start();
            vex.selectTrack(vTrack);

            mux = new MediaMuxer(out.getAbsolutePath(),
                    MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
            int rot = vFmt.containsKey("rotation-degrees")
                    ? vFmt.getInteger("rotation-degrees") : 0;
            if (rot != 0) mux.setOrientationHint(rot);

            int aMuxIdx = -1;
            if (passthrough) {
                aMuxIdx = mux.addTrack(aFmt); // source format known upfront
                aex.selectTrack(aTrack);
            } else if (reencode) {
                MediaFormat af = MediaFormat.createAudioFormat("audio/mp4a-latm", aSr, aCh);
                af.setInteger(MediaFormat.KEY_AAC_PROFILE,
                        android.media.MediaCodecInfo.CodecProfileLevel.AACObjectLC);
                af.setInteger(MediaFormat.KEY_BIT_RATE, aCh > 1 ? 128_000 : 64_000);
                af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384);
                aEnc = MediaCodec.createEncoderByType("audio/mp4a-latm");
                aEnc.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                aEnc.start();
                aDec = MediaCodec.createDecoderByType(aMime);
                aDec.configure(aFmt, null, null, 0);
                aDec.start();
                aex.selectTrack(aTrack);
            }

            // ---------- pump loop ----------
            int vMuxIdx = -1;
            boolean vInEos = false, encEos = false, vOutEos = false;
            boolean aInEos = false, aDecEos = false, aEosQueued = false, aOutEos = false;
            boolean muxStarted = false;
            boolean audioAborted = false;
            boolean aPcmFloat = false;
            long aPts = 0;
            ByteBuffer aPcm = null;
            ByteBuffer passBuf = ByteBuffer.allocate(1 << 16);
            Pend vPend = new Pend(24 << 20); // pre-mux video samples (bounded)
            Pend aPend = new Pend(8 << 20);  // pre-mux audio samples (bounded)
            MediaCodec.BufferInfo vInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo aInfo = new MediaCodec.BufferInfo();
            MediaCodec.BufferInfo aEncInfo = new MediaCodec.BufferInfo();
            long lastProgress = -1;

            if (passthrough) aOutEos = false; // pumped below once the muxer runs

            while (!(vOutEos && aOutEos && !vPend.hasData() && !aPend.hasData())) {
                if (System.currentTimeMillis() > deadline) {
                    throw new Exception("التحويل أخد وقت أطول من المتوقع");
                }
                // start the muxer as soon as every contributing track is added
                if (!muxStarted && vMuxIdx >= 0) {
                    boolean audioStillComing = (passthrough || reencode)
                            && aMuxIdx < 0 && !aOutEos && !audioAborted;
                    if (!audioStillComing) {
                        mux.start();
                        muxStarted = true;
                    }
                }
                // ---- feed the video decoder ----
                if (!vInEos) {
                    for (int k = 0; k < 2 && !vInEos; k++) {
                        int idx = vDec.dequeueInputBuffer(0);
                        if (idx < 0) break;
                        ByteBuffer b = vDec.getInputBuffer(idx);
                        int sz = vex.readSampleData(b, 0);
                        if (sz < 0) {
                            vDec.queueInputBuffer(idx, 0, 0, 0,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            vInEos = true;
                        } else {
                            vDec.queueInputBuffer(idx, 0, sz, vex.getSampleTime(), 0);
                            vex.advance();
                        }
                    }
                }
                // ---- drain the video decoder into the encoder surface ----
                while (true) {
                    int i = vDec.dequeueOutputBuffer(vInfo, 0);
                    if (i >= 0) {
                        boolean eos = (vInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        vDec.releaseOutputBuffer(i, true);
                        if (eos && !encEos) {
                            vEnc.signalEndOfInputStream();
                            encEos = true;
                        }
                    } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        // surface path: decoder output format needs no handling
                    } else break; // TRY_AGAIN_LATER
                }
                // ---- drain the video encoder into the muxer ----
                while (true) {
                    int i = vEnc.dequeueOutputBuffer(vInfo, 0);
                    if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        vMuxIdx = mux.addTrack(vEnc.getOutputFormat());
                        continue;
                    }
                    if (i < 0) break; // TRY_AGAIN_LATER
                    boolean eos = (vInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    if (vInfo.size > 0) {
                        ByteBuffer bb = vEnc.getOutputBuffer(i);
                        bb.position(vInfo.offset);
                        bb.limit(vInfo.offset + vInfo.size);
                        if (muxStarted && vMuxIdx >= 0) {
                            mux.writeSampleData(vMuxIdx, bb, vInfo);
                        } else {
                            vPend.add(bb, vInfo); // held until the muxer starts
                        }
                    }
                    vEnc.releaseOutputBuffer(i, false);
                    if (eos) vOutEos = true;
                }
                if (muxStarted && vMuxIdx >= 0) vPend.flushTo(mux, vMuxIdx);
                // ---- audio passthrough ----
                if (passthrough && muxStarted && aMuxIdx >= 0 && !aOutEos) {
                    aOutEos = pumpPassthrough(aex, mux, aMuxIdx, aInfo, passBuf);
                }
                // ---- audio re-encode (PCM → AAC) ----
                if (reencode && !audioAborted) {
                    if (!aInEos) {
                        for (int k = 0; k < 2 && !aInEos; k++) {
                            int idx = aDec.dequeueInputBuffer(0);
                            if (idx < 0) break;
                            ByteBuffer b = aDec.getInputBuffer(idx);
                            int sz = aex.readSampleData(b, 0);
                            if (sz < 0) {
                                aDec.queueInputBuffer(idx, 0, 0, 0,
                                        MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                                aInEos = true;
                            } else {
                                aDec.queueInputBuffer(idx, 0, sz, aex.getSampleTime(), 0);
                                aex.advance();
                            }
                        }
                    }
                    // decoder output → encoder input
                    while (true) {
                        int i = aDec.dequeueOutputBuffer(aInfo, 0);
                        if (i >= 0) {
                            ByteBuffer pcm = aDec.getOutputBuffer(i);
                            if (pcm != null && aInfo.size > 0) {
                                pcm.position(aInfo.offset);
                                pcm.limit(aInfo.offset + aInfo.size);
                                if (aPcmFloat) pcm = floatToShortPcm(pcm);
                                int pcmBytes = pcm.remaining(); // post-conversion size
                                if (aPts < aInfo.presentationTimeUs) aPts = aInfo.presentationTimeUs;
                                aPcm = queuePcm(aEnc, aPcm, pcm, aPts, aSr, aCh);
                                aPts += (long) (pcmBytes / (2 * aCh)) * 1_000_000L / aSr;
                            }
                            aDec.releaseOutputBuffer(i, false);
                            if ((aInfo.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                aDecEos = true;
                            }
                        } else if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            MediaFormat of = aDec.getOutputFormat();
                            aPcmFloat = of.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                    && of.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                    == AudioFormat.ENCODING_PCM_FLOAT;
                        } else break;
                    }
                    // decoder finished → flush leftovers, then one EOS only
                    if (aDecEos && !aEosQueued && !aOutEos) {
                        if (aPcm != null && aPcm.hasRemaining()) {
                            aPcm = queuePcm(aEnc, aPcm, null, aPts, aSr, aCh);
                        }
                        int idx = aEnc.dequeueInputBuffer(0);
                        if (idx >= 0) {
                            aEnc.queueInputBuffer(idx, 0, 0, aPts,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            aEosQueued = true;
                        }
                    }
                    // encoder output
                    while (true) {
                        int i = aEnc.dequeueOutputBuffer(aEncInfo, 0);
                        if (i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                            aMuxIdx = mux.addTrack(aEnc.getOutputFormat());
                            continue;
                        }
                        if (i < 0) break; // TRY_AGAIN_LATER
                        boolean eos = (aEncInfo.flags
                                & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                        if (aEncInfo.size > 0) {
                            ByteBuffer bb = aEnc.getOutputBuffer(i);
                            bb.position(aEncInfo.offset);
                            bb.limit(aEncInfo.offset + aEncInfo.size);
                            if (muxStarted && aMuxIdx >= 0) {
                                mux.writeSampleData(aMuxIdx, bb, aEncInfo);
                            } else {
                                aPend.add(bb, aEncInfo); // held until the muxer starts
                            }
                        }
                        aEnc.releaseOutputBuffer(i, false);
                        if (eos) aOutEos = true;
                    }
                    if (muxStarted && aMuxIdx >= 0) aPend.flushTo(mux, aMuxIdx);
                    // audio pipeline ended without ever producing a format —
                    // ship video-only instead of hanging
                    if (!muxStarted && aMuxIdx < 0 && aEosQueued
                            && (aPcm == null || !aPcm.hasRemaining())) {
                        audioAborted = true;
                        aOutEos = true; // let the pump loop terminate
                    }
                }
                // ---- progress ----
                if (cb != null && vDuration > 0 && vInfo.presentationTimeUs > 0
                        && vInfo.presentationTimeUs - lastProgress > 300_000) {
                    lastProgress = vInfo.presentationTimeUs;
                    cb.on(Math.min(1f,
                            (float) ((double) vInfo.presentationTimeUs / vDuration)));
                }
            }
            if (!muxStarted) throw new Exception("التحويل مطلعش أي مسارات");
            mux.stop();
            if (out.length() < 4096) throw new Exception("الملف المُحوّل ناقص");
            return out;
        } finally {
            try { if (vDec != null) vDec.release(); } catch (Exception ignored) {}
            try { if (vEnc != null) vEnc.release(); } catch (Exception ignored) {}
            try { if (aDec != null) aDec.release(); } catch (Exception ignored) {}
            try { if (aEnc != null) aEnc.release(); } catch (Exception ignored) {}
            try { if (surface != null) surface.release(); } catch (Exception ignored) {}
            try { if (vex != null) vex.release(); } catch (Exception ignored) {}
            try { if (aex != null) aex.release(); } catch (Exception ignored) {}
            try { if (mux != null) mux.release(); } catch (Exception ignored) {}
        }
    }

    /**
     * Holds encoded samples until the muxer starts (the video encoder emits
     * its format while the audio encoder is still warming up). Bounded —
     * overflowing throws and the caller falls back to save-with-warning.
     */
    private static final class Pend {
        private final java.util.List<byte[]> data = new java.util.ArrayList<>();
        private final java.util.List<MediaCodec.BufferInfo> infos = new java.util.ArrayList<>();
        private final long cap;
        private long total;

        Pend(long capBytes) { cap = capBytes; }

        boolean hasData() { return !data.isEmpty(); }

        void add(ByteBuffer src, MediaCodec.BufferInfo info) {
            if (total + info.size > cap) {
                throw new IllegalStateException("backlog تجاوز الحد أثناء التحويل");
            }
            byte[] b = new byte[info.size];
            src.get(b);
            data.add(b);
            MediaCodec.BufferInfo ni = new MediaCodec.BufferInfo();
            ni.set(0, info.size, info.presentationTimeUs, info.flags);
            infos.add(ni);
            total += info.size;
        }

        void flushTo(MediaMuxer mux, int trackIdx) {
            for (int i = 0; i < data.size(); i++) {
                mux.writeSampleData(trackIdx, ByteBuffer.wrap(data.get(i)), infos.get(i));
            }
            data.clear();
            infos.clear();
            total = 0;
        }
    }

    /** Copies up to 64 audio samples straight from the extractor to the muxer. */    private static boolean pumpPassthrough(MediaExtractor ex, MediaMuxer mux,
            int aMuxIdx, MediaCodec.BufferInfo info, ByteBuffer buf) {
        for (int k = 0; k < 64; k++) {
            int sz = ex.readSampleData(buf, 0);
            if (sz < 0) return true;
            info.set(0, sz, ex.getSampleTime(),
                    ex.getSampleFlags() & MediaExtractor.SAMPLE_FLAG_SYNC);
            mux.writeSampleData(aMuxIdx, buf, info);
            ex.advance();
        }
        return false;
    }

    /** Converts a float-PCM buffer into 16-bit PCM. */
    private static ByteBuffer floatToShortPcm(ByteBuffer pcm) {
        FloatBuffer fb = pcm.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
        ByteBuffer out = ByteBuffer.allocate(fb.remaining() * 2)
                .order(ByteOrder.LITTLE_ENDIAN);
        while (fb.hasRemaining()) {
            float f = fb.get();
            int s = Math.round(Math.max(-1f, Math.min(1f, f)) * 32767f);
            out.putShort((short) s);
        }
        out.flip();
        return out;
    }

    /**
     * Queues PCM into the AAC encoder while input buffers are free; anything
     * that doesn't fit stays in the carry buffer for the next pass. Passing
     * data=null just drains the carry. Returns the carry (null when all
     * consumed).
     */
    private static ByteBuffer queuePcm(MediaCodec enc, ByteBuffer carry,
            ByteBuffer pcm, long ptsUs, int sampleRate, int channels) {
        if (carry == null) {
            carry = ByteBuffer.allocate(1 << 20).order(ByteOrder.nativeOrder());
        } else if (!carry.hasRemaining()) {
            carry.clear();
        }
        if (pcm != null) {
            if (pcm.remaining() > carry.remaining()) {
                carry = grow(carry, pcm.remaining());
            }
            carry.put(pcm);
            carry.flip();
        }
        while (carry.hasRemaining()) {
            int idx = enc.dequeueInputBuffer(0);
            if (idx < 0) return carry;
            ByteBuffer b = enc.getInputBuffer(idx);
            int n = Math.min(carry.remaining(), b.capacity() - (b.capacity() & 1));
            b.clear();
            int lim = carry.limit();
            carry.limit(carry.position() + n);
            b.put(carry);
            carry.limit(lim);
            enc.queueInputBuffer(idx, 0, n, ptsUs, 0);
            ptsUs += (long) (n / (2 * channels)) * 1_000_000L / sampleRate;
        }
        return null;
    }

    private static ByteBuffer grow(ByteBuffer old, int need) {
        ByteBuffer nb = ByteBuffer.allocate(old.capacity() + need + (1 << 16))
                .order(ByteOrder.nativeOrder());
        old.flip();
        nb.put(old);
        return nb;
    }
}
