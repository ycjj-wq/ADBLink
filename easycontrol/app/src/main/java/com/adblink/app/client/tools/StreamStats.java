package com.adblink.app.client.tools;

/** Counts encoded payloads per session, independently of whether the overlay is visible. */
public final class StreamStats {
  private long bytes, frames, lastBytes, lastFrames, lastSample;
  private long lastEcho = -1, lastReply = -1, rtt;
  private double fps, mbps;

  StreamStats(long now) { lastSample = now; }

  synchronized void video(int size, boolean config) {
    bytes += size;
    if (!config) frames++;
  }

  synchronized void pong(long sentAt, long now) {
    if (sentAt <= lastEcho || sentAt > now || sentAt < 0) return;
    lastEcho = sentAt;
    lastReply = now;
    rtt = now - sentAt;
  }

  public synchronized Sample sample(long now) {
    long elapsed = now - lastSample;
    if (elapsed >= 800) {
      fps = (frames - lastFrames) * 1000.0 / elapsed;
      mbps = (bytes - lastBytes) * .008 / elapsed;
      lastSample = now;
      lastBytes = bytes;
      lastFrames = frames;
    }
    return new Sample(fps, mbps, bytes, lastEcho, lastReply < 0 || now - lastReply > 5000 ? -1 : rtt);
  }

  public static final class Sample {
    public final double fps, mbps;
    public final long bytes, echo, latencyMs;
    Sample(double fps, double mbps, long bytes, long echo, long latency) {
      this.fps = fps;
      this.mbps = mbps;
      this.bytes = bytes;
      this.echo = echo;
      latencyMs = latency;
    }
  }
}
