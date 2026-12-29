# Libraries ship their own rules, except for these.

# OneSignal creates it from its name in the manifest. Its own rule keeps the
# class but not the constructor.
-keep class dev.daily.PushService { <init>(); }

# OneSignal reads these by name around every change we make to a push, and
# leaves the change out when one is missing.
-keepclassmembers class androidx.core.app.NotificationCompat$Builder {
    android.app.Notification mNotification;
    java.lang.CharSequence mContentText;
    java.lang.CharSequence mContentTitle;
}
