package com.adblink.app.entity;

/**
 * 被控端应用信息（迁移自 skyadb 的应用管理能力）。
 */
public class AppInfo {
  public final String packageName;
  public String label;
  public final boolean isSystem;
  public boolean enabled;

  public AppInfo(String packageName, String label, boolean isSystem, boolean enabled) {
    this.packageName = packageName;
    this.label = label == null ? packageName : label;
    this.isSystem = isSystem;
    this.enabled = enabled;
  }
}
