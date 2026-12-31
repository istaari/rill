-keep class org.libtorrent4j.** { *; }
-dontwarn org.libtorrent4j.**
-keep public class dev.rill.client.Rill
-keep public class dev.rill.client.MainActivity
-keep public class dev.rill.client.TransferService
-keepclassmembers class * extends org.libtorrent4j.swig.alert_notify_callback {
    public void on_alert();
}
