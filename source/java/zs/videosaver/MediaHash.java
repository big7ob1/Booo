package zs.videosaver;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;

/**
 * v6.5 — perceptual double-download guard (#5 of the architecture list).
 *
 * A 64-bit dHash of the first video frame (or the image itself): the frame
 * is squeezed to a 9×8 grayscale grid and each row becomes "is this pixel
 * brighter than its right neighbour" — 63 comparison bits. Two encodings of
 * the same clip hash nearly identically, so a Hamming distance of ≤ 8 bits
 * means "the same video you already have" — regardless of resolution,
 * container, bitrate or watermark banner.
 *
 * Pure android.media — no native code, no ML library. Works on video files
 * and images; a failed decode returns null and the guard silently skips
 * (never blocks a download just because the thumbnail wouldn't decode).
 */
public final class MediaHash {

    private MediaHash() {}

    /** dHash hex for a local video path, or null when undecodable. */
    public static String videoFile(String path) {
        MediaMetadataRetriever mm = new MediaMetadataRetriever();
        try {
            mm.setDataSource(path);
            Bitmap f = mm.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            return f == null ? null : dHash(f);
        } catch (Throwable t) {
            return null;
        } finally {
            try { mm.release(); } catch (Throwable ignored) {}
        }
    }

    /** dHash hex for an image/any file reachable by MediaStore/SAF uri. */
    public static String imageUri(Context c, Uri uri) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        try (java.io.InputStream in = c.getContentResolver().openInputStream(uri)) {
            BitmapFactory.decodeStream(in, null, o);
        } catch (Throwable t) {
            return null;
        }
        o = new BitmapFactory.Options();
        o.inSampleSize = Math.max(1, Math.min(o.outWidth, o.outHeight) / 96);
        try (java.io.InputStream in = c.getContentResolver().openInputStream(uri)) {
            Bitmap b = BitmapFactory.decodeStream(in, null, o);
            return b == null ? null : dHash(b);
        } catch (Throwable t) {
            return null;
        }
    }

    /** dHash hex for a saved video reachable only by uri (MediaStore/SAF). */
    public static String videoUri(Context c, Uri uri) {
        MediaMetadataRetriever mm = new MediaMetadataRetriever();
        try {
            mm.setDataSource(c, uri);
            Bitmap f = mm.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            return f == null ? null : dHash(f);
        } catch (Throwable t) {
            return null;
        } finally {
            try { mm.release(); } catch (Throwable ignored) {}
        }
    }

    /** 16-hex-char dHash of any bitmap. */
    public static String dHash(Bitmap src) {
        try {
            int W = 9, H = 8;
            Bitmap small = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(small);
            cv.drawBitmap(src, null,
                    new android.graphics.Rect(0, 0, W, H), null);
            int[][] g = new int[H][W];
            for (int y = 0; y < H; y++) {
                for (int x = 0; x < W; x++) {
                    int px = small.getPixel(x, y);
                    g[y][x] = (Color.red(px) * 299 + Color.green(px) * 587
                            + Color.blue(px) * 114) / 1000;
                }
            }
            long bits = 0;
            int bit = 0;
            for (int y = 0; y < H; y++) {
                for (int x = 0; x < W - 1; x++) {
                    if (g[y][x] < g[y][x + 1]) bits |= (1L << bit);
                    bit++;
                }
            }
            return String.format("%016x", bits);
        } catch (Throwable t) {
            return null;
        }
    }

    /** Bit difference between two dHash hexes (64 = totally different). */
    public static int hamming(String a, String b) {
        if (a == null || b == null || a.length() != b.length()) return 64;
        try {
            return Long.bitCount(Long.parseLong(a, 16) ^ Long.parseLong(b, 16));
        } catch (Exception e) {
            return 64;
        }
    }

    /** ≤8 differing bits on a 63-bit hash — same clip, different encoding. */
    public static boolean isDupe(String a, String b) {
        return hamming(a, b) <= 8;
    }
}
