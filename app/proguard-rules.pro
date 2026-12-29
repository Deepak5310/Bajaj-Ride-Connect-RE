# Keep Android callback entry points through release optimization.
-keepclassmembers class com.bajaj.rideconnect.re.** extends android.bluetooth.BluetoothGattCallback {
    public <methods>;
}

-keepclassmembers class com.bajaj.rideconnect.re.** extends android.bluetooth.le.ScanCallback {
    public <methods>;
}

-keepclassmembers class com.bajaj.rideconnect.re.PulsarNotificationService {
    public <methods>;
}

-keepclassmembers class com.bajaj.rideconnect.re.** extends android.media.session.MediaController$Callback {
    public <methods>;
}
