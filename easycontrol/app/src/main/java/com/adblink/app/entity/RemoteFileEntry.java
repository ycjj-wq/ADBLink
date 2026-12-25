package com.adblink.app.entity;

/**
 * 被控端文件条目（迁移自 skyadb 的 RemoteFileEntry）。
 */
public class RemoteFileEntry {
  public final String name;
  public final String path;
  public final boolean isDirectory;
  public final long sizeBytes;

  public RemoteFileEntry(String name, String path, boolean isDirectory, long sizeBytes) {
    this.name = name;
    this.path = path;
    this.isDirectory = isDirectory;
    this.sizeBytes = sizeBytes;
  }
}
