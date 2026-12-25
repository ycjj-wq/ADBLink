package com.adblink.app.client.decode;

import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaFormat;
import android.media.audiofx.LoudnessEnhancer;
import android.os.Build;
import android.os.Handler;

import androidx.annotation.NonNull;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.concurrent.LinkedBlockingQueue;

import com.adblink.app.helper.WavWriter;

public class AudioDecode {

  private MediaCodec decodec;
  private AudioTrack audioTrack;
  private LoudnessEnhancer loudnessEnhancer;
  private WavWriter wavWriter;
  private static final int SAMPLE_RATE = 48000;
  private static final int CHANNELS = 2;
  private static final int BYTES_PER_SAMPLE = 2;
  private static final int AUDIO_PACKET_SIZE = SAMPLE_RATE * CHANNELS * BYTES_PER_SAMPLE * 40 / 1000;

  private final MediaCodec.Callback callback = new MediaCodec.Callback() {
    @Override
    public void onInputBufferAvailable(@NonNull MediaCodec mediaCodec, int inIndex) {
      intputBufferQueue.offer(inIndex);
    }

    @Override
    public void onOutputBufferAvailable(@NonNull MediaCodec mediaCodec, int outIndex, @NonNull MediaCodec.BufferInfo bufferInfo) {
      try {
        ByteBuffer buffer = decodec.getOutputBuffer(outIndex);
        if (buffer == null) return;
        ByteBuffer playBuffer = buffer.duplicate();
        audioTrack.write(playBuffer, bufferInfo.size, AudioTrack.WRITE_NON_BLOCKING);
        if (wavWriter != null) {
          try {
            wavWriter.writePcm(buffer, bufferInfo.size);
          } catch (Exception ignored) {
          }
        }
      } catch (RuntimeException ignored) {
      } finally {
        try { mediaCodec.releaseOutputBuffer(outIndex, false); } catch (IllegalStateException ignored) {}
      }
    }

    @Override
    public void onError(@NonNull MediaCodec mediaCodec, @NonNull MediaCodec.CodecException e) {
    }

    @Override
    public void onOutputFormatChanged(@NonNull MediaCodec mediaCodec, @NonNull MediaFormat format) {
    }
  };

  public AudioDecode(int codecId, ByteBuffer csd0, Handler playHandler) throws IOException {
    this(codecId, csd0, playHandler, null);
  }

  public AudioDecode(int codecId, ByteBuffer csd0, Handler playHandler, WavWriter wavWriter) throws IOException {
    this.wavWriter = wavWriter;
    boolean useOpus = codecId == 0x6f707573;
    String mime = useOpus ? MediaFormat.MIMETYPE_AUDIO_OPUS : MediaFormat.MIMETYPE_AUDIO_AAC;
    decodec = MediaCodec.createDecoderByType(mime);
    MediaFormat decodecFormat = MediaFormat.createAudioFormat(mime, SAMPLE_RATE, CHANNELS);
    decodecFormat.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, AUDIO_PACKET_SIZE);
    csd0.position(0);
    decodecFormat.setByteBuffer("csd-0", csd0);
    if (useOpus) {
      ByteBuffer csd12ByteBuffer = ByteBuffer.wrap(new byte[]{0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00, 0x00});
      decodecFormat.setByteBuffer("csd-1", csd12ByteBuffer);
      decodecFormat.setByteBuffer("csd-2", csd12ByteBuffer);
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && playHandler != null) {
      decodec.setCallback(callback, playHandler);
    } else decodec.setCallback(callback);
    try {
      decodec.configure(decodecFormat, null, null, 0);
      setAudioTrack();
      decodec.start();
    } catch (RuntimeException failed) {
      release();
      throw failed;
    }
    // 创建音频放大器
    try {
      setLoudnessEnhancer();
    } catch (Throwable ignored) {
      // 部分机型不支持 LoudnessEnhancer，不影响录音
    }
  }

  public void release() {
    try { decodec.stop(); } catch (RuntimeException ignored) {}
    try { decodec.release(); } catch (RuntimeException ignored) {}
    if (audioTrack != null) {
      try { audioTrack.stop(); } catch (RuntimeException ignored) {}
      try { audioTrack.release(); } catch (RuntimeException ignored) {}
    }
    if (loudnessEnhancer != null) {
      try { loudnessEnhancer.release(); } catch (RuntimeException ignored) {}
    }
    // The recorder owns the WAV writer and closes it after the decoder stops.
  }

  private final LinkedBlockingQueue<Integer> intputBufferQueue = new LinkedBlockingQueue<>();

  public void decodeIn(ByteBuffer data, long pts) throws InterruptedException {
    try {
      int size = data.remaining();
      int inIndex = intputBufferQueue.take();
      ByteBuffer input = decodec.getInputBuffer(inIndex);
      if (input == null) return;
      input.clear();
      input.put(data);
      decodec.queueInputBuffer(inIndex, 0, size, pts, 0);
    } catch (IllegalStateException ignored) {
    }
  }

  // 创建 AudioTrack
  private void setAudioTrack() {
    int bufferSize = Math.min(AudioTrack.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT) * 8,
      16 * AUDIO_PACKET_SIZE);
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
      AudioTrack.Builder audioTrackBuild = new AudioTrack.Builder();
      AudioAttributes.Builder audioAttributesBulider = new AudioAttributes.Builder();
      audioAttributesBulider.setUsage(AudioAttributes.USAGE_MEDIA);
      audioAttributesBulider.setContentType(AudioAttributes.CONTENT_TYPE_MUSIC);
      AudioFormat.Builder audioFormat = new AudioFormat.Builder();
      audioFormat.setEncoding(AudioFormat.ENCODING_PCM_16BIT);
      audioFormat.setSampleRate(SAMPLE_RATE);
      audioFormat.setChannelMask(AudioFormat.CHANNEL_OUT_STEREO);
      audioTrackBuild.setAudioAttributes(audioAttributesBulider.build())
        .setAudioFormat(audioFormat.build())
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(bufferSize);
      audioTrack = audioTrackBuild.build();
    } else {
      audioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, SAMPLE_RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        bufferSize, AudioTrack.MODE_STREAM);
    }
    audioTrack.play();
  }

  // 创建音频放大器
  private void setLoudnessEnhancer() {
    loudnessEnhancer = new LoudnessEnhancer(audioTrack.getAudioSessionId());
    loudnessEnhancer.setTargetGain(3000);
    loudnessEnhancer.setEnabled(true);
  }
}
