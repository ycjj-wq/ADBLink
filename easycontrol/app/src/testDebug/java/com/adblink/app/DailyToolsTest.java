package com.adblink.app;

import android.app.Application;
import android.content.ClipData;
import android.content.Intent;
import android.net.Uri;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;
import org.robolectric.annotation.ConscryptMode;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@Config(application = Application.class, sdk = 28)
public class DailyToolsTest {
  @Test public void acceptsStreamsInOrderAndRemovesDuplicateClipData() {
    Uri first = Uri.parse("content://photos/1");
    Uri second = Uri.parse("content://photos/2");
    Intent share = new Intent(Intent.ACTION_SEND_MULTIPLE);
    share.setClipData(ClipData.newRawUri("first", first));
    share.putParcelableArrayListExtra(Intent.EXTRA_STREAM, new ArrayList<>(Arrays.asList(first, second, Uri.parse("file:///private"))));
    assertEquals(Arrays.asList(first, second), SendFilesActivity.files(share));
    assertEquals(Collections.singletonList(first), SendFilesActivity.files(new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, first)));
    assertTrue(SendFilesActivity.files(new Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_TEXT, "not a file")).isEmpty());
  }

  @Test public void acceptsMultiDocumentPickerWithoutDataUri() {
    ClipData clip = ClipData.newRawUri("one", Uri.parse("content://files/1"));
    clip.addItem(new ClipData.Item(Uri.parse("content://files/2")));
    Intent intent = new Intent();
    intent.setClipData(clip);
    assertNull(intent.getData());
    assertEquals(2, SendFilesActivity.files(intent).size());
  }
}
