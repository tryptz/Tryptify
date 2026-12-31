package android

class Manifest private constructor() {
    object permission {
        const val ACCESS_NETWORK_STATE = "android.permission.ACCESS_NETWORK_STATE"
        const val ACCESS_WIFI_STATE = "android.permission.ACCESS_WIFI_STATE"
        const val BLUETOOTH_CONNECT = "android.permission.BLUETOOTH_CONNECT"
        const val FOREGROUND_SERVICE = "android.permission.FOREGROUND_SERVICE"
        const val INTERNET = "android.permission.INTERNET"
        const val MODIFY_AUDIO_SETTINGS = "android.permission.MODIFY_AUDIO_SETTINGS"
        const val POST_NOTIFICATIONS = "android.permission.POST_NOTIFICATIONS"
        const val READ_EXTERNAL_STORAGE = "android.permission.READ_EXTERNAL_STORAGE"
        const val READ_MEDIA_AUDIO = "android.permission.READ_MEDIA_AUDIO"
        const val READ_MEDIA_IMAGES = "android.permission.READ_MEDIA_IMAGES"
        const val READ_MEDIA_VIDEO = "android.permission.READ_MEDIA_VIDEO"
        const val RECORD_AUDIO = "android.permission.RECORD_AUDIO"
        const val VIBRATE = "android.permission.VIBRATE"
        const val WAKE_LOCK = "android.permission.WAKE_LOCK"
        const val WRITE_EXTERNAL_STORAGE = "android.permission.WRITE_EXTERNAL_STORAGE"
        const val DUMP = "android.permission.DUMP"
    }
}
