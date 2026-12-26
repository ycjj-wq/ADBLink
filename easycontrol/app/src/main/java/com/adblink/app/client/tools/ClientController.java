package com.adblink.app.client.tools;

import static android.content.ClipDescription.MIMETYPE_TEXT_PLAIN;

import android.annotation.SuppressLint;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.SystemClock;
import android.view.View;
import android.os.HandlerThread;
import android.util.Pair;
import android.widget.Toast;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.TextureView;
import android.view.ViewGroup;

import androidx.annotation.NonNull;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.adblink.app.R;
import com.adblink.app.client.Client;
import com.adblink.app.client.view.FullActivity;
import com.adblink.app.client.view.MiniView;
import com.adblink.app.client.view.SmallView;
import com.adblink.app.entity.AppData;
import com.adblink.app.entity.Device;
import com.adblink.app.entity.MyInterface;
import com.adblink.app.helper.PublicTools;

public class ClientController implements TextureView.SurfaceTextureListener {
  private final Device device;
  public final ScreenRecorder recorder;
  public final StreamQuality quality;
  final StreamStats stats = new StreamStats(SystemClock.elapsedRealtime());
  private boolean showStats, padEnabled, dismissingMenu;
  private long nextPing;
  private final Touchpad pad;
  private final PlayerOverlay overlay;

  private final ClientStream clientStream;
  private final MyInterface.MyFunction handle;
  private final TextureView textureView = new TextureView(AppData.applicationContext);
  private SurfaceTexture surfaceTexture;

  private volatile SmallView smallView;
  private MiniView miniView;
  private FullActivity fullView;
  private boolean openingFull;
  public final String playerId = java.util.UUID.randomUUID().toString();

  private volatile Pair<Integer, Integer> videoSize;
  private volatile Pair<Integer, Integer> maxSize;
  private Pair<Integer, Integer> surfaceSize;

  // 执行线程
  private final HandlerThread mainThread = new HandlerThread("adblink_client_main");
  private Handler mainHandler;

  public ClientController(Device device, ClientStream clientStream, MyInterface.MyFunction handle) {
    this.device = device;
    recorder = new ScreenRecorder(device);
    this.clientStream = clientStream;
    this.handle = handle;
    mainThread.start();
    mainHandler = new Handler(mainThread.getLooper());
    textureView.setSurfaceTextureListener(this);
    quality = new StreamQuality(device.maxSize, device.maxFps, device.maxVideoBit);
    pad = new Touchpad(textureView, new Touchpad.Output() {
      public void touch(int action, float x, float y) {
        sendTouch(action, 0, x, y);
      }
      public void scroll(float x, float y, float horizontal, float vertical) {
        Pair<Integer, Integer> size = videoSize;
        if (size != null) handleAction("writeByteBuffer", ControlPacket.scroll(pixel(x, size.first), pixel(y, size.second),
          size.first, size.second, horizontal, vertical), 0);
      }
      public void redraw() { redrawPointer(); }
    });
    overlay = new PlayerOverlay(textureView, pad);
    setTouchListener();
    // 启动子服务
    mainHandler.post(this::otherService);
  }

  public void handleAction(String action, ByteBuffer byteBuffer, int delay) {
    if (delay == 0) mainHandler.post(() -> handleAction(action, byteBuffer));
    else mainHandler.postDelayed(() -> handleAction(action, byteBuffer), delay);
  }

  private void handleAction(String action, ByteBuffer byteBuffer) {
    try {
      switch (action) {
        case "changeToSmall":
        case "changeToFull":
        case "changeToMini":
          AppData.uiHandler.post(() -> switchWindow(action, byteBuffer));
          break;
        case "changeToApp":
          changeToApp();
          break;
        case "buttonPower":
          sendKey(26, 0);
          break;
        case "buttonWake":
          sendKey(KeyEvent.KEYCODE_WAKEUP, 0);
          break;
        case "buttonLock":
          sendKey(KeyEvent.KEYCODE_SLEEP, 0);
          break;
        case "buttonLight":
          clientStream.writeToControl(ControlPacket.createSetDisplayPower(true));
          break;
        case "buttonLightOff":
          clientStream.writeToControl(ControlPacket.createSetDisplayPower(false));
          break;
        case "buttonBack":
          sendKey(4, 0);
          break;
        case "buttonHome":
          sendKey(3, 0);
          break;
        case "buttonSwitch":
          sendKey(187, 0);
          break;
        case "buttonRotate":
          clientStream.writeToControl(ControlPacket.createRotateDevice());
          break;
        case "checkSizeAndSite":
          checkSizeAndSite();
          break;
        case "checkClipBoard":
          checkClipBoard();
          break;
        case "updateSite":
          updateSite(byteBuffer);
          break;
        case "updateMaxSize":
          updateMaxSize(byteBuffer);
          break;
        case "updateVideoSize":
          updateVideoSize(byteBuffer);
          break;
        case "runShell":
          runShell(byteBuffer);
          break;
        case "setClipBoard":
          setClipBoard(byteBuffer);
          break;
        case "writeByteBuffer":
        default:
          if (byteBuffer != null) clientStream.writeToControl(byteBuffer);
          break;
      }
    } catch (Exception ignored) {
      byte[] err = ("controller" + AppData.applicationContext.getString(R.string.toast_stream_closed) + action).getBytes(StandardCharsets.UTF_8);
      AppData.uiHandler.post(() -> {
        // A late error from a previous connection must not close a replacement session.
        if (Client.getClientController(device.uuid) == this) Client.sendAction(device.uuid, "close", ByteBuffer.wrap(err), 0);
      });
    }
  }

  void streamFailed(Exception error) {
    PublicTools.logToast("stream", error.toString(), false);
    AppData.uiHandler.post(() -> {
      if (Client.getClientController(device.uuid) == this) {
        Client.sendAction(device.uuid, "close", ByteBuffer.wrap(AppData.applicationContext
          .getString(R.string.toast_stream_closed).getBytes(StandardCharsets.UTF_8)), 0);
      }
    });
  }

  private void otherService() {
    handleAction("checkClipBoard", null, 0);
    handleAction("checkSizeAndSite", null, 0);
    mainHandler.postDelayed(this::otherService, 2000);
  }

  private void sendKey(int keyCode, int metaState) throws Exception {
    clientStream.writeToControl(ControlPacket.createInjectKeycode(KeyEvent.ACTION_DOWN, keyCode, 0, metaState));
    clientStream.writeToControl(ControlPacket.createInjectKeycode(KeyEvent.ACTION_UP, keyCode, 0, metaState));
  }

  // Window ownership and all view operations stay on the main thread.
  public void setFullView(FullActivity activity) {
    openingFull = false;
    if (smallView != null) smallView.hide();
    if (miniView != null) miniView.hide();
    fullView = activity;
  }

  public void clearFullView(FullActivity activity) {
    if (fullView == activity) fullView = null;
  }

  public Pair<Integer, Integer> getVideoSize() { return videoSize; }

  public TextureView getTextureView() {
    return textureView;
  }

  public void attachTexture(ViewGroup parent) {
    if (textureView.getParent() == parent) return;
    if (textureView.getParent() instanceof ViewGroup) {
      ((ViewGroup) textureView.getParent()).removeView(textureView);
    }
    parent.addView(textureView, 0);
  }

  // Called on the UI thread after the user picks a different live player.
  public boolean switchDisplay(ClientController target) {
    if (target == this || Client.getClientController(device.uuid) != this ||
        Client.getClientController(target.device.uuid) != target || !Client.isMirroring(target.device.uuid)) return false;
    try {
      if (!target.present()) return false;
      // An explicit switch must not auto-restore the previous full screen on the mini timer.
      if (FullActivity.canFloat()) switchWindow("changeToMini", null);
      return true;
    } catch (RuntimeException error) {
      PublicTools.logToast("switch-display", error.toString(), false);
      return false;
    }
  }

  public boolean present() {
    if (openingFull || (fullView != null && fullView.inForeground())) return false;
    FullActivity background = fullView;
    if (!launchFull()) return false;
    if (background != null) {
      background.hide();
      clearFullView(background);
    }
    return true;
  }

  private void changeToFull() {
    if (fullView != null || openingFull || launchFull()) return;
    Toast.makeText(AppData.applicationContext, R.string.mirror_unavailable, Toast.LENGTH_SHORT).show();
    // A failed initial launch must not leave an invisible player running.
    if ((smallView == null || !smallView.isShow()) && (miniView == null || !miniView.isShowing())) Client.sendAction(device.uuid, "close", null, 0);
  }

  private boolean launchFull() {
    Intent intent = new Intent(AppData.applicationContext, FullActivity.class);
    intent.putExtra("uuid", device.uuid).putExtra("playerId", playerId);
    android.app.Activity activity = AppData.mainActivity;
    try {
      if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) activity.startActivity(intent);
      else AppData.applicationContext.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
      openingFull = true;
      return true;
    } catch (RuntimeException error) {
      PublicTools.logToast("full-window", error.toString(), false);
      return false;
    }
  }

  private void switchWindow(String action, ByteBuffer returnMode) {
    if (Client.getClientController(device.uuid) != this || openingFull) return;
    if ("changeToFull".equals(action)) {
      changeToFull();
      return;
    }
    if (!FullActivity.canFloat()) {
      // Automatic startup falls back to full screen. Only a deliberate tap opens the prompt.
      if (fullView == null) changeToFull();
      else if (returnMode == null) fullView.requestOverlay(action);
      return;
    }
    boolean mini = "changeToMini".equals(action);
    try {
      // Keep the existing player until WindowManager has accepted the new overlay.
      if (mini) {
        if (miniView == null) miniView = new MiniView(device.uuid);
        miniView.show(returnMode);
        if (smallView != null) smallView.hide();
      } else {
        if (smallView == null) smallView = new SmallView(device.uuid);
        if (smallView.isShow()) return;
        smallView.show();
        if (miniView != null) miniView.hide();
        updateSite(null);
      }
    } catch (RuntimeException error) {
      PublicTools.logToast("overlay", error.toString(), false);
      if (mini && miniView != null) miniView.hide();
      if (!mini && smallView != null) smallView.hide();
      if (fullView != null) fullView.restorePlayer();
      else if (smallView == null || !smallView.isShow()) changeToFull();
      Toast.makeText(AppData.applicationContext, R.string.overlay_failed, Toast.LENGTH_LONG).show();
      return;
    }
    if (fullView != null) {
      fullView.hide();
      fullView = null;
    }
  }

  private synchronized void changeToApp() throws Exception {
    if (!FullActivity.canFloat()) {
      PublicTools.logToast("controller", AppData.applicationContext.getString(R.string.toast_float_per), true);
      return;
    }
    // 获取当前APP
    String output = clientStream.runShell("dumpsys window | grep mCurrentFocus=Window");
    // 创建匹配器
    Matcher matcher = Pattern.compile(" ([a-zA-Z0-9._]+)/").matcher(output);
    // 进行匹配
    if (matcher.find()) {
      Device tempDevice = device.clone(String.valueOf(UUID.randomUUID()));
      tempDevice.name = "----";
      tempDevice.startApp = matcher.group(1);
      // 为了错开界面
      tempDevice.smallX += 200;
      tempDevice.smallY += 200;
      tempDevice.smallLength -= 200;
      tempDevice.miniY += 200;
      Client.startDevice(tempDevice);
    }
  }

  private void hide() {
    if (fullView != null) fullView.hide();
    fullView = null;
    if (smallView != null) smallView.hide();
    if (miniView != null) miniView.hide();
  }

  public void close() {
    recorder.close();
    AppData.uiHandler.post(this::hide);
    // Drain queued close actions before tearing down the control socket.
    if (!mainHandler.post(clientStream::close)) clientStream.close();
    mainThread.quitSafely();
    if (surfaceTexture != null) surfaceTexture.release();
  }

  private final int minLength = PublicTools.dp2px(200f);

  private void updateMaxSize(ByteBuffer byteBuffer) {
    int width = Math.max(byteBuffer.getInt(), minLength);
    int height = Math.max(byteBuffer.getInt(), minLength);
    this.maxSize = new Pair<>(width, height);
    AppData.uiHandler.post(this::reCalculateTextureViewSize);
  }

  private void updateVideoSize(ByteBuffer byteBuffer) {
    int width = byteBuffer.getInt();
    int height = byteBuffer.getInt();
    if (width <= 100 || height <= 100) return;
    AppData.uiHandler.post(() -> {
      pad.cancel();
      this.videoSize = new Pair<>(width, height);
      reCalculateTextureViewSize();
      handleAction("updateSite", null, 0);
    });
  }

  private void updateSite(ByteBuffer byteBuffer) {
    if (smallView == null || videoSize == null || !smallView.isShow()) return;
    int x;
    int y;
    boolean isAuto = byteBuffer == null;
    if (videoSize.first < videoSize.second) {
      x = isAuto ? device.smallX : byteBuffer.getInt();
      y = isAuto ? device.smallY : byteBuffer.getInt();
      device.smallX = x;
      device.smallY = y;
    } else {
      x = isAuto ? device.smallXLan : byteBuffer.getInt();
      y = isAuto ? device.smallYLan : byteBuffer.getInt();
      device.smallXLan = x;
      device.smallYLan = y;
    }
    AppData.uiHandler.post(() -> {
      if (smallView != null && smallView.isShow()) smallView.updateView(x, y);
    });
  }

  // 重新计算TextureView大小
  private void reCalculateTextureViewSize() {
    if (maxSize == null || videoSize == null) return;
    Pair<Integer, Integer> maxSize = this.maxSize;
    if (smallView != null && smallView.isShow()) {
      if (videoSize.first < videoSize.second) maxSize = new Pair<>(this.maxSize.first, this.maxSize.first);
      else maxSize = new Pair<>(this.maxSize.second, this.maxSize.second);
    }
    // 根据原画面大小videoSize计算在maxSize空间内的最大缩放大小
    int tmp1 = videoSize.second * maxSize.first / videoSize.first;
    // 横向最大不会超出
    if (maxSize.second > tmp1) surfaceSize = new Pair<>(maxSize.first, tmp1);
      // 竖向最大不会超出
    else surfaceSize = new Pair<>(videoSize.first * maxSize.second / videoSize.second, maxSize.second);
    // 更新大小
    ViewGroup.LayoutParams layoutParams = textureView.getLayoutParams();
    if (layoutParams == null) return;
    layoutParams.width = surfaceSize.first;
    layoutParams.height = surfaceSize.second;
    textureView.setLayoutParams(layoutParams);
  }

  // 检查画面是否超出
  private void checkSizeAndSite() {
    // 碎碎念，感谢 波瑠卡 的关爱，今天一家四口一起去医院进年货去了，每人提了一袋子(´；ω；`)
    if (smallView != null) AppData.uiHandler.post(smallView::checkSizeAndSite);
  }

  public boolean touchpad() { return padEnabled; }
  public boolean performance() { return showStats; }

  public void setTouchpad(boolean enabled) {
    pad.cancel();
    padEnabled = enabled;
    overlay.pointer(enabled);
  }

  private void redrawPointer() { overlay.invalidateSelf(); }

  public void setPerformance(boolean enabled) {
    showStats = enabled;
    if (enabled) refreshStats();
    else overlay.clear();
  }

  public boolean applyQuality(int index, boolean auto) {
    if (recorder.active()) return false;
    int[] limits = quality.get(index);
    handleAction("writeByteBuffer", ControlPacket.quality(limits[0], limits[1], limits[2]), 0);
    quality.select(index, auto, SystemClock.elapsedRealtime());
    return true;
  }

  /** Called by the attached player only. Don't generate traffic for hidden metrics in manual mode. */
  public void refreshStats() {
    if (!showStats && !quality.adaptive()) return;
    long now = SystemClock.elapsedRealtime();
    StreamStats.Sample sample = stats.sample(now);
    if (now >= nextPing) {
      nextPing = now + 1900;
      handleAction("writeByteBuffer", ControlPacket.ping(now), 0);
    }
    if (showStats && videoSize != null) overlay.show(sample, videoSize.first, videoSize.second);
    int target = quality.suggested(sample, now, recorder.active());
    if (target != quality.index()) applyQuality(target, true);
  }

  @SuppressLint("ClickableViewAccessibility")
  private void setTouchListener() {
    textureView.setOnTouchListener((view, event) -> {
      int action = event.getActionMasked();
      if (action == MotionEvent.ACTION_DOWN) {
        View panel = view.getRootView().findViewById(R.id.bar_view);
        dismissingMenu = panel != null && panel.getVisibility() == View.VISIBLE;
        if (dismissingMenu) panel.setVisibility(View.GONE);
      }
      if (dismissingMenu || videoSize == null || view.getWidth() == 0 || view.getHeight() == 0) return true;
      if (padEnabled) pad.accept(event);
      else if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN)
        createTouchPacket(event, MotionEvent.ACTION_DOWN, event.getActionIndex());
      else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP)
        createTouchPacket(event, MotionEvent.ACTION_UP, event.getActionIndex());
      else for (int i = 0; i < event.getPointerCount(); i++) createTouchPacket(event,
        action == MotionEvent.ACTION_CANCEL ? MotionEvent.ACTION_UP : MotionEvent.ACTION_MOVE, i);
      return true;
    });
  }

  private final int[] pointerList = new int[64];

  private void createTouchPacket(MotionEvent event, int action, int i) {
    int x = (int) event.getX(i);
    int y = (int) event.getY(i);
    int p = event.getPointerId(i);
    if (p < 0 || p >= 32) return;
    if (action == MotionEvent.ACTION_MOVE && Math.abs(pointerList[p] - x) < 4 && Math.abs(pointerList[32 + p] - y) < 4) return;
    pointerList[p] = x;
    pointerList[32 + p] = y;
    sendTouch(action, p, (float) x / textureView.getWidth(), (float) y / textureView.getHeight());
  }

  static int pixel(float fraction, int length) {
    return Math.max(0, Math.min(length - 1, (int) (fraction * length)));
  }

  private void sendTouch(int action, int id, float x, float y) {
    Pair<Integer, Integer> size = videoSize;
    if (size == null) return;
    handleAction("writeByteBuffer", ControlPacket.createInjectTouchEvent(action, id,
      pixel(x, size.first), pixel(y, size.second), size.first, size.second,
      action == MotionEvent.ACTION_UP ? 0f : 1f, 0, 0), 0);
  }

  // 剪切板
  private String nowClipboardText = "";

  private void checkClipBoard() {
    if (!device.listenClip) return;
    ClipData clipBoard = AppData.clipBoard.getPrimaryClip();
    if (clipBoard != null && clipBoard.getItemCount() > 0
        && !com.adblink.protocol.QrProtocol.CLIP_LABEL.equals(clipBoard.getDescription().getLabel())) {
      String newClipBoardText = String.valueOf(clipBoard.getItemAt(0).getText());
      if (!Objects.equals(nowClipboardText, newClipBoardText)) {
        nowClipboardText = newClipBoardText;
        handleAction("writeByteBuffer", ControlPacket.createSetClipboard(System.nanoTime(), nowClipboardText, false), 0);
      }
    }
  }

  private void setClipBoard(ByteBuffer byteBuffer) {
    nowClipboardText = new String(byteBuffer.array());
    AppData.clipBoard.setPrimaryClip(ClipData.newPlainText(MIMETYPE_TEXT_PLAIN, nowClipboardText));
  }

  private void runShell(ByteBuffer byteBuffer) throws Exception {
    String cmd = new String(byteBuffer.array());
    clientStream.runShell(cmd);
  }

  @Override
  public void onSurfaceTextureAvailable(@NonNull SurfaceTexture surfaceTexture, int i, int i1) {
    // 初始化
    if (this.surfaceTexture == null) {
      this.surfaceTexture = surfaceTexture;
      handle.run();
    } else if (surfaceTexture != this.surfaceTexture) textureView.setSurfaceTexture(this.surfaceTexture);
  }

  @Override
  public void onSurfaceTextureSizeChanged(@NonNull SurfaceTexture surfaceTexture, int i, int i1) {
  }

  @Override
  public boolean onSurfaceTextureDestroyed(@NonNull SurfaceTexture surfaceTexture) {
    return false;
  }

  @Override
  public void onSurfaceTextureUpdated(@NonNull SurfaceTexture surfaceTexture) {
  }

}
