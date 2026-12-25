package com.adblink.app.client.tools;

import android.app.Activity;
import android.app.Application;
import android.os.Looper;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import org.junit.Before;
import org.junit.After;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.TimeUnit;
import static android.view.MotionEvent.*;
import static org.junit.Assert.*;
import static org.robolectric.Shadows.shadowOf;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28, qualifiers = "w360dp-h800dp-mdpi")
public class TouchpadTest implements Touchpad.Output {
  private ActivityController<Activity> activity;
  private Touchpad pad;
  private final List<Integer> events = new ArrayList<>();
  private float scroll;

  @Before public void setup() {
    activity = Robolectric.buildActivity(Activity.class).setup();
    View surface = new View(activity.get());
    activity.get().setContentView(surface);
    surface.layout(0, 0, 320, 640);
    pad = new Touchpad(surface, this);
  }

  @After public void cleanup() { activity.close(); }
  public void redraw() {}
  public void touch(int action, float x, float y) { events.add(action); }
  public void scroll(float x, float y, float horizontal, float vertical) { scroll += vertical; }

  private void send(int action, float x, float y) {
    MotionEvent event = MotionEvent.obtain(0, 0, action, x, y, 0);
    pad.accept(event);
    event.recycle();
  }

  private void two(int action, int y) {
    PointerCoords[] coords = {new PointerCoords(), new PointerCoords()};
    coords[0].x = 50;
    coords[1].x = 100;
    coords[0].y = coords[1].y = y;
    MotionEvent event = MotionEvent.obtain(0, 0, action, 2, new int[]{0,1}, coords, 0, 1, 1, 0, 0, 0, 0);
    pad.accept(event);
    event.recycle();
  }

  @Test public void motionOnlyMovesPointerAndTapClicksAtCurrentPosition() {
    send(ACTION_DOWN, 0, 0);
    send(ACTION_MOVE, 64, 128);
    send(ACTION_UP, 64, 128);
    assertTrue(events.isEmpty());
    assertEquals(.75f, pad.x(), .001);
    assertEquals(.75f, pad.y(), .001);
    send(ACTION_DOWN, 2, 6);
    send(ACTION_UP, 2, 6);
    assertEquals(Arrays.asList(ACTION_DOWN, ACTION_UP), events);
    assertEquals(.75f, pad.x(), .001);
  }

  @Test public void dragIsReleasedOnceOnCancelAndClampedAtEdges() {
    send(ACTION_DOWN, 10, 10);
    shadowOf(Looper.getMainLooper()).idleFor(ViewConfiguration.getLongPressTimeout()+1, TimeUnit.MILLISECONDS);
    assertTrue(pad.pressed());
    send(ACTION_MOVE, 900, -900);
    send(ACTION_CANCEL, 900, -900);
    pad.cancel();
    assertEquals(Arrays.asList(ACTION_DOWN, ACTION_MOVE, ACTION_UP), events);
    assertEquals(1, pad.x(), .001);
    assertEquals(0, pad.y(), .001);
    assertEquals(319, ClientController.pixel(pad.x(), 320));
  }

  @Test public void twoFingerScrollNeverClicksOrMovesPointer() {
    send(ACTION_DOWN, 50, 80);
    two(ACTION_POINTER_DOWN | (1 << ACTION_POINTER_INDEX_SHIFT), 80);
    two(ACTION_MOVE, 122);
    two(ACTION_POINTER_UP | (1 << ACTION_POINTER_INDEX_SHIFT), 122);
    send(ACTION_UP, 50, 122);
    assertTrue(events.isEmpty());
    assertEquals(1, scroll, .001);
    assertEquals(.5f, pad.y(), .001);
  }
}
