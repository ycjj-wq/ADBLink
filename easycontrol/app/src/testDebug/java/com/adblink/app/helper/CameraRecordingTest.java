package com.adblink.app.helper;

import android.app.Application;
import android.content.Context;

import com.adblink.app.client.tools.ClientStream;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.nio.ByteBuffer;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28)
public class CameraRecordingTest {
  private final byte[] config = {0,0,0,1,103,1,2,0,0,0,1,104,1,2};

  private ClientStream.Frame frame(long flags) {
    return new ClientStream.Frame(flags, ByteBuffer.wrap(new byte[]{0,0,0,1,101,2,3,4}));
  }

  @Test public void recordingStartsOnSyncSampleAndFinishesOnlyOnce() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    CameraRecording recorder = new CameraRecording(context, "test-camera.mp4", 0x68323634, 1280, 720, config);
    assertEquals(7, CameraRecording.ppsOffset(config));
    assertFalse(recorder.write(frame(1L << 62)));
    assertFalse(recorder.write(frame(40000)));
    ClientStream.Frame sync = frame((1L << 61) | 90000);
    assertTrue(recorder.write(sync));
    assertEquals(0, sync.data.position());
    assertFalse(recorder.write(frame(90000)));
    assertNotNull(recorder.finish(context));
    assertNull(recorder.finish(context));
    assertFalse(recorder.write(sync));
  }

  @Test public void switchingBeforeFirstKeyframeDoesNotPublishAnEmptyFile() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    CameraRecording recorder = new CameraRecording(context, "empty-camera.mp4", 0x68323635, 720, 1280, config);
    assertFalse(recorder.write(frame(33)));
    assertNull(recorder.finish(context));
    assertFalse(recorder.write(frame(1L << 61)));
  }

  @Test public void pausedScreenRecordingWaitsForKeyframeAndLeavesDecoderBuffersAlone() throws Exception {
    Context context = RuntimeEnvironment.getApplication();
    CameraRecording recorder = new CameraRecording(context, "screen.mp4", 0x68323634, 1280, 720, config,
      new byte[]{0x11, (byte)0x90}, "Screen");
    assertTrue(recorder.write(frame((1L << 61) | 1000)));
    ClientStream.Frame audio = frame(1010);
    recorder.writeAudio(audio);
    assertEquals(0, audio.data.position());
    recorder.pause(true);
    recorder.write(frame(2000));
    recorder.pause(false);
    recorder.write(frame(3000000));
    assertEquals(0L, (long) org.robolectric.util.ReflectionHelpers.getField(recorder, "lastPts"));
    recorder.write(frame((1L << 61) | 4000000));
    assertEquals(11L, (long) org.robolectric.util.ReflectionHelpers.getField(recorder, "lastPts"));
    assertNotNull(recorder.finish(context));
  }
}
