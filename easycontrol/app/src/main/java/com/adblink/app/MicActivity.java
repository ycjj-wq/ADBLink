package com.adblink.app;

import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.Toast;

import java.io.File;
import java.nio.ByteBuffer;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import com.adblink.app.client.decode.AudioDecode;
import com.adblink.app.client.tools.CaptureSession;
import com.adblink.app.client.tools.ClientStream;
import com.adblink.app.databinding.ActivityMicBinding;
import com.adblink.app.helper.DiagnosticLogger;
import com.adblink.app.helper.RecordingFileHelper;
import com.adblink.app.helper.ViewTools;
import com.adblink.app.helper.WavWriter;

public class MicActivity extends DeviceManagerActivity {

  private static final long PACKET_FLAG_CONFIG = 1L << 62;
  private static final int CODEC_AAC = 0x616163;
  private static final int CODEC_OPUS = 0x6f707573;
  private static final int CODEC_RAW = 0x00726177;

  private ActivityMicBinding activityMicBinding;
  private CaptureSession capture;
  private final ExecutorService worker = Executors.newSingleThreadExecutor();
  private AudioDecode audioDecode;
  private AudioTrack rawAudioTrack;
  private WavWriter wavWriter;
  private File wavFile;
  private String wavName;
  private int audioCodecId;
  private HandlerThread playThread;
  private Handler playHandler;
  private boolean stopped;
  private Handler uiHandler;
  private long recordStartAt;
  private Runnable recordTimer;

  @Override
  protected void onCreate(Bundle savedInstanceState) {
    super.onCreate(savedInstanceState);
    ViewTools.setStatusAndNavBar(this);
    ViewTools.setLocale(this);
    activityMicBinding = ActivityMicBinding.inflate(getLayoutInflater());
    setContentView(activityMicBinding.getRoot());
    uiHandler = new Handler(Looper.getMainLooper());

    if (!bindDevice(savedInstanceState)) return;

    activityMicBinding.backButton.setOnClickListener(v -> finish());
    activityMicBinding.buttonStop.setOnClickListener(v -> stopAndSave());
    playThread = new HandlerThread("adblink_mic", Thread.MAX_PRIORITY);
    playThread.start();
    playHandler = new Handler(playThread.getLooper());
    startSession();
  }

  private void showStatus(Runnable action) {
    postResult(() -> {
      if (!stopped) action.run();
    });
  }

  private void startSession() {
    DiagnosticLogger.record("Mic", "start session");
    capture = new CaptureSession(device, session, CaptureSession.MODE_MIC, null, new CaptureSession.Listener() {
      @Override
      public void onConnected() {
        showStatus(() -> activityMicBinding.micStatus.setText(R.string.mic_connected));
      }

      @Override
      public void onVideoStarted(int codecId, int width, int height) {
      }

      @Override
      public void onVideoFrame(ClientStream.Frame frame) {
      }

      @Override
      public void onAudioStarted(int codecId) {
        audioCodecId = codecId;
        showStatus(() -> {
          activityMicBinding.micStatus.setText(R.string.mic_recording);
          startRecordTimer();
        });
      }

      @Override
      public void onAudioFrame(ClientStream.Frame frame) {
        try {
          if (audioCodecId == CODEC_RAW) {
            handleRawPcm(frame);
            return;
          }
          if (audioDecode == null && (frame.ptsAndFlags & PACKET_FLAG_CONFIG) != 0) {
            if (audioCodecId != CODEC_AAC && audioCodecId != CODEC_OPUS) {
              DiagnosticLogger.record("Mic", "unsupported codec: " + Integer.toHexString(audioCodecId));
              failRecording(R.string.mic_codec_error);
              return;
            }
            if (wavWriter == null) {
              try {
                createWavFile();
              } catch (Exception e) {
                DiagnosticLogger.record("Mic", "wav create failed: " + e);
                failRecording(R.string.mic_save_fail);
                return;
              }
            }
            audioDecode = new AudioDecode(audioCodecId, frame.data, playHandler, wavWriter);
          } else if (audioDecode != null) {
            audioDecode.decodeIn(frame.data, frame.ptsAndFlags & ((1L << 61) - 1));
          }
        } catch (InterruptedException stopped) {
          Thread.currentThread().interrupt();
        } catch (Exception error) {
          DiagnosticLogger.record("Mic", "audio frame failed: " + error);
          failRecording(R.string.mic_codec_error);
        }
      }

      @Override
      public void onReconnecting(int attempt) {
        finishSegment();
        showStatus(() -> {
          stopRecordTimer();
          activityMicBinding.micStatus.setText(getString(R.string.capture_reconnecting, attempt));
        });
      }

      @Override
      public void onError(String message) {
        finishSegment();
        showStatus(() -> {
          stopRecordTimer();
          if (message != null && message.contains("audio unavailable")) {
            activityMicBinding.micStatus.setText(R.string.mic_unavailable);
          } else {
            activityMicBinding.micStatus.setText(R.string.mic_connect_fail);
          }
        });
      }
    });
    capture.start(worker);
  }

  private void failRecording(int reason) {
    capture.close();
    finishSegment();
    showStatus(() -> {
      stopRecordTimer();
      activityMicBinding.micStatus.setText(reason);
    });
  }

  // 原始 PCM：不经解码器，直接播放并写入 WAV（48kHz 双声道 16bit，与服务端 AudioConfig 一致）
  private void handleRawPcm(ClientStream.Frame frame) {
    try {
      if (rawAudioTrack == null) {
        if (wavWriter == null) {
          createWavFile();
        }
        int minBuf = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        rawAudioTrack = new AudioTrack(AudioManager.STREAM_MUSIC, 48000, AudioFormat.CHANNEL_OUT_STEREO,
          AudioFormat.ENCODING_PCM_16BIT, Math.max(minBuf * 2, 8192), AudioTrack.MODE_STREAM);
        rawAudioTrack.play();
      }
      ByteBuffer data = frame.data.duplicate();
      byte[] pcm = new byte[data.remaining()];
      data.get(pcm);
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
        rawAudioTrack.write(pcm, 0, pcm.length, AudioTrack.WRITE_NON_BLOCKING);
      } else {
        rawAudioTrack.write(pcm, 0, pcm.length);
      }
      if (wavWriter != null) wavWriter.writePcm(frame.data.duplicate(), frame.data.remaining());
    } catch (Exception error) {
      DiagnosticLogger.record("Mic", "PCM failed: " + error);
      failRecording(R.string.mic_save_fail);
    }
  }

  private void createWavFile() throws Exception {
    File dir = new File(getExternalFilesDir(null), "ADBLink");
    if (!dir.exists()) dir.mkdirs();
    wavName = RecordingFileHelper.buildFileName("mic", device.name, null, "wav");
    wavFile = new File(dir, wavName);
    wavWriter = new WavWriter(wavFile);
  }

  private void stopAndSave() {
    if (stopped) return;
    stopped = true;
    stopRecordTimer();
    if (capture != null) {
      capture.close();
      // Release and publish after the final frame, off the main thread.
      worker.execute(() -> {
        finishSegment();
        playThread.quitSafely();
      });
    }
    worker.shutdown();
    if (!isFinishing() && !isDestroyed()) finish();
  }

  private void finishSegment() {
    releaseRecorder();
    if (wavFile == null) return;
    if (wavFile.length() > 44) {
      String saved = RecordingFileHelper.publishToDownloads(this, wavFile, wavName, "audio/wav", "Mic");
      String path = saved != null ? saved : wavFile.getAbsolutePath();
      uiHandler.post(() -> Toast.makeText(getApplicationContext(), getString(R.string.mic_saved) + path, Toast.LENGTH_LONG).show());
    } else {
      wavFile.delete();
    }
    wavFile = null;
  }

  private void startRecordTimer() {
    stopRecordTimer();
    recordStartAt = SystemClock.elapsedRealtime();
    recordTimer = new Runnable() {
      @Override
      public void run() {
        long seconds = (SystemClock.elapsedRealtime() - recordStartAt) / 1000;
        activityMicBinding.micStatus.setText(getString(R.string.mic_recording_timer, RecordingFileHelper.formatElapsed(seconds)));
        uiHandler.postDelayed(this, 1000);
      }
    };
    uiHandler.post(recordTimer);
  }

  private void stopRecordTimer() {
    if (recordTimer != null) {
      uiHandler.removeCallbacks(recordTimer);
      recordTimer = null;
    }
  }

  private void releaseRecorder() {
    if (audioDecode != null) audioDecode.release();
    audioDecode = null;
    if (rawAudioTrack != null) {
      try {
        rawAudioTrack.stop();
        rawAudioTrack.release();
      } catch (Exception ignored) {
      }
      rawAudioTrack = null;
    }
    if (wavWriter != null) {
      try {
        wavWriter.close();
      } catch (Exception ignored) {
      }
      wavWriter = null;
    }
  }

  @Override
  protected void onStop() {
    stopAndSave();
    super.onStop();
  }

  @Override
  protected void onDestroy() {
    stopAndSave();
    super.onDestroy();
  }
}
