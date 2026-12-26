# Keep Android callback entry points through release optimization.
-keepclassmembers class * extends android.bluetooth.BluetoothGattCallback {
    public <methods>;
}

-keepclassmembers class * extends android.bluetooth.le.ScanCallback {
    public <methods>;
}

-keep class * extends android.service.notification.NotificationListenerService {
    public <methods>;
}

-keepclassmembers class * extends android.media.session.MediaController$Callback {
    public <methods>;
}

-repackageclasses ''
