package com.adblink.app.client.tools;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Map;

import org.junit.Test;
import static org.junit.Assert.*;

public class AppLabelStreamTest {
  private final AppLabelStream labels = new AppLabelStream(new HashSet<>(Arrays.asList("test.one", "test.two")));

  private void receive(String data) {
    labels.read(ByteBuffer.wrap(data.getBytes(StandardCharsets.UTF_8)));
  }

  @Test public void splitUtf8AndIncompleteTailDoNotLoseCompletedLabels() {
    byte[] data = "noise\r\nEASYLABEL\ttest.one\t应用相册 📸\r\nEASYLABEL\ttest.two\t地图".getBytes(StandardCharsets.UTF_8);
    for (byte b : data) labels.read(ByteBuffer.wrap(new byte[]{b}));
    Map<String, String> early = labels.snapshot();
    assertEquals("应用相册 📸", early.get("test.one"));
    assertFalse(early.containsKey("test.two"));
    receive("\n");
    assertEquals("地图", labels.snapshot().get("test.two"));
    assertEquals(1, early.size());
  }

  @Test public void onlyNamesForRequestedPackagesAreAccepted() {
    receive("EASYLABEL\ttest.one\tApp name\nEASYLABEL\ttest.one\ttest.one\nEASYLABEL\ttest.two\t \nEASYLABEL\ttest.other\tUnknown\n");
    receive("EASYLABEL\ttest.two\t" + new String(new char[4200]).replace('\0', 'a') + "\n");
    assertEquals(1, labels.size());
    assertEquals("App name", labels.snapshot().get("test.one"));
    receive("EASYLABEL\ttest.two\tTools\n");
    assertEquals(2, labels.size());
  }
}
