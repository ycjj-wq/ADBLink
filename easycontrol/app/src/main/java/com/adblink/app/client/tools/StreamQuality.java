package com.adblink.app.client.tools;

/** Owned by one player on the UI thread. Only deliberate selection enables adaptation. */
public final class StreamQuality {
  public static final int CUSTOM = 5;
  private final int[][] limits;
  private int index;
  private boolean adaptive;
  private long lastEcho = -1;
  private int slow, fast;
  private long holdUntil;

  StreamQuality(int size, int fps, int mbps) {
    limits = new int[][] {{size, fps, mbps}, {800, 20, 1}, {1280, 30, 2}, {1600, 60, 4},
      {1920, 60, 8}, {size, fps, mbps}};
  }

  public int index() { return index; }
  public boolean adaptive() { return adaptive; }
  public int[] get(int i) { return limits[i].clone(); }

  public void setCustom(int size, int fps, int mbps) {
    ControlPacket.quality(size, fps, mbps); // validate against the bundled server
    limits[CUSTOM] = new int[]{size, fps, mbps};
  }

  void select(int preset, boolean auto, long now) {
    index = preset;
    adaptive = auto;
    slow = fast = 0;
    holdUntil = now + 8000;
  }

  // Ignore stale samples and static-screen FPS. Upgrade more slowly than we downgrade.
  int suggested(StreamStats.Sample sample, long now, boolean recording) {
    if (!adaptive || recording || sample.latencyMs < 0 || now < holdUntil) {
      slow = fast = 0;
      lastEcho = sample.echo;
      return index;
    }
    if (sample.echo <= lastEcho) return index;
    lastEcho = sample.echo;
    slow = sample.latencyMs >= 180 ? slow + 1 : 0;
    fast = sample.latencyMs <= 65 ? fast + 1 : 0;
    if (slow >= 3 && index > 1) return index - 1;
    if (fast >= 6 && index < 4) return index + 1;
    return index;
  }
}
