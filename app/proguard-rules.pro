# Keep the AccessibilityService component name stable for Android's enabled-service
# setting and ComponentName checks. Keep only framework entry points; R8 can still
# shrink, optimize, and obfuscate the rest of the service and its helpers.
-keep,allowoptimization class com.zero.clean.MaintenanceAccessibilityService {
    <init>();
    public void onServiceConnected();
    public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent);
    public void onInterrupt();
    public void onDestroy();
}