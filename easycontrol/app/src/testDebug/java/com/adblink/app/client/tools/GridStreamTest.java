package com.adblink.app.client.tools;

import android.app.Application;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;
import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28)
public class GridStreamTest {
  @Test public void previewServerIsVideoOnlyAndLeavesPowerUntouched() {
    String command = GridStream.command(204);
    for (String required : new String[]{" scid=cc ", " video=true ", " audio=false ", " control=false ",
      " power_on=false ", " stay_awake=false ", " power_off_on_close=false ", " cleanup=false ",
      " max_fps=8 ", " max_size=640 ", " clipboard_autosync=false"})
      assertTrue(required, command.contains(required));
    assertFalse(command.contains("new_display"));
    assertTrue(command.endsWith("\n"));
  }
}
