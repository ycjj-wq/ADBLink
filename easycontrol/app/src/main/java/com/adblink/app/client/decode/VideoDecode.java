package com.adblink.app.client.decode;

import android.media.MediaCodec;
import android.media.MediaFormat;
import android.os.Build;
import android.os.Handler;
import android.view.Surface;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;

public class VideoDecode {

  private MediaCodec decodec;
  private final MediaCodec.Callback callback = new MediaCodec.Callback() {
    @Override
    public void onInputBufferAvailable(@NonNull MediaCodec mediaCodec, int inIndex) {
      inputBufferQueue.offer(inIndex);
    }

    @Override
    public void onOutputBufferAvailable(@NonNull MediaCodec mediaCodec, int outIndex, @NonNull MediaCodec.BufferInfo bufferInfo) {
      try {
        mediaCodec.releaseOutputBuffer(outIndex, true);
      } catch (Throwable ignored) {
      }
    }

    @Override
    public void onError(@NonNull MediaCodec mediaCodec, @NonNull MediaCodec.CodecException e) {
      inputBufferQueue.offer(-1);
    }

    @Override
    public void onOutputFormatChanged(@NonNull MediaCodec mediaCodec, @NonNull MediaFormat format) {
    }
  };

  public VideoDecode(int codecId, int width, int height, Surface surface, Handler playHandler) throws IOException {
    String mime = codecIdToMime(codecId);
    try {
      String codecName = DecodecTools.getVideoDecoder(codecId == 0x68323635);
      if (Objects.equals(codecName, "")) decodec = MediaCodec.createDecoderByType(mime);
      else decodec = MediaCodec.createByCodecName(codecName);
    } catch (Exception ignored) {
      decodec = MediaCodec.createDecoderByType(mime);
    }
    try {
      MediaFormat format = MediaFormat.createVideoFormat(mime, width, height);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && playHandler != null) decodec.setCallback(callback, playHandler);
      else decodec.setCallback(callback);
      decodec.configure(format, surface, null, 0);
      decodec.start();
    } catch (RuntimeException error) {
      release();
      throw error;
    }
  }

  public void release() {
    inputBufferQueue.offer(-1);
    try { decodec.release(); } catch (RuntimeException ignored) {}
  }

  private final LinkedBlockingQueue<Integer> inputBufferQueue = new LinkedBlockingQueue<>();

  public void decodeConfig(ByteBuffer data) throws InterruptedException {
    queue(data, 0, MediaCodec.BUFFER_FLAG_CODEC_CONFIG);
  }

  public void decodeIn(ByteBuffer data, long pts) throws InterruptedException {
    queue(data, pts, 0);
  }

  private void queue(ByteBuffer data, long pts, int flags) throws InterruptedException {
    int inIndex = inputBufferQueue.take();
    if (inIndex < 0) throw new IllegalStateException("Video decoder stopped");
    ByteBuffer input = decodec.getInputBuffer(inIndex);
    if (input == null || input.capacity() < data.remaining()) throw new IllegalStateException("Invalid decoder buffer");
    int size = data.remaining();
    input.clear();
    input.put(data);
    decodec.queueInputBuffer(inIndex, 0, size, pts, flags);
  }

  private static String codecIdToMime(int codecId) {
    switch (codecId) {
      case 0x68323634:
        return MediaFormat.MIMETYPE_VIDEO_AVC; // h264
      case 0x68323635:
        return MediaFormat.MIMETYPE_VIDEO_HEVC; // h265
      case 0x00617631:
        return MediaFormat.MIMETYPE_VIDEO_AV1; // av1
      case 0x00767038:
        return MediaFormat.MIMETYPE_VIDEO_VP8; // vp8
      case 0x00767039:
        return MediaFormat.MIMETYPE_VIDEO_VP9; // vp9
      default:
        throw new IllegalArgumentException("Unknown video codec id: " + Integer.toHexString(codecId));
    }
  }
}
