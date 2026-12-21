set -e
mkdir -p app/src/main/java/pl/lektor app/src/main/res/layout app/src/main/res/values app/src/main/res/values-night app/src/main/res/drawable app/src/main/res/mipmap-anydpi-v26
cat > 'app/src/main/AndroidManifest.xml' <<'EOF_X'
<?xml version="1.0" encoding="utf-8"?>
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE" />
    <uses-permission android:name="android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK" />
    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />
    <queries>
        <intent>
            <action android:name="android.intent.action.TTS_SERVICE" />
        </intent>
    </queries>
    <application
        android:allowBackup="true"
        android:icon="@mipmap/ic_launcher"
        android:label="Lektor"
        android:theme="@style/AppTheme">
        <activity
            android:name=".MainActivity"
            android:exported="true"
            android:launchMode="singleTask"
            android:windowSoftInputMode="adjustResize">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
            <intent-filter>
                <action android:name="android.intent.action.SEND" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="text/plain" />
            </intent-filter>
            <intent-filter android:label="Czytaj na głos">
                <action android:name="android.intent.action.PROCESS_TEXT" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:mimeType="text/plain" />
            </intent-filter>
        </activity>
        <service
            android:name=".ReaderService"
            android:exported="false"
            android:foregroundServiceType="mediaPlayback" />
    </application>
</manifest>
EOF_X
D=app/src/main/res/drawable
vec() {
cat > "$D/$1.xml" <<EOF_X
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="28dp" android:height="28dp" android:viewportWidth="24" android:viewportHeight="24">
    <path android:fillColor="$2" android:pathData="$3"/>
</vector>
EOF_X
}
SPK='M3,9v6h4l5,5V4L7,9H3zM16.5,12c0,-1.77 -1.02,-3.29 -2.5,-4.03v8.05c1.48,-0.73 2.5,-2.25 2.5,-4.02zM14,3.23v2.06c2.89,0.86 5,3.54 5,6.71s-2.11,5.85 -5,6.71v2.06c4.01,-0.91 7,-4.49 7,-8.77s-2.99,-7.86 -7,-8.77z'
vec ic_play '#FFFFFF' 'M8,5v14l11,-7z'
vec ic_pause '#FFFFFF' 'M7,5h4v14H7zM13,5h4v14h-4z'
vec ic_play_dark '#1C1D22' 'M8,5v14l11,-7z'
vec ic_pause_dark '#1C1D22' 'M7,5h4v14H7zM13,5h4v14h-4z'
vec ic_prev '#FFFFFF' 'M6,6h2v12H6zM9.5,12L18,6v12z'
vec ic_next '#FFFFFF' 'M16,6h2v12h-2zM6,18l8.5,-6L6,6z'
vec ic_stop '#FFFFFF' 'M7,7h10v10H7z'
vec ic_notif '#FFFFFF' "$SPK"
cat > "$D/ic_launcher_fg.xml" <<EOF_X
<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:translateX="30" android:translateY="30" android:scaleX="2" android:scaleY="2">
        <path android:fillColor="#FFCC33" android:pathData="$SPK"/>
    </group>
</vector>
EOF_X
cat > "$D/round_acc.xml" <<'EOF_X'
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="@color/acc"/>
</shape>
EOF_X
cat > "$D/round_dim.xml" <<'EOF_X'
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#33FFFFFF"/>
</shape>
EOF_X
cat > "$D/box.xml" <<'EOF_X'
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="@color/card"/>
    <stroke android:width="2dp" android:color="@color/line"/>
    <corners android:radius="14dp"/>
</shape>
EOF_X
cat > 'app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml' <<'EOF_X'
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@color/deep"/>
    <foreground android:drawable="@drawable/ic_launcher_fg"/>
</adaptive-icon>
EOF_X
cat > 'app/src/main/res/values/colors.xml' <<'EOF_X'
<resources>
    <color name="deep">#1F3A5F</color>
    <color name="acc">#FFCC33</color>
    <color name="card">#FFFFFF</color>
    <color name="line">#E4DCCB</color>
    <color name="bg">#FBF7EE</color>
</resources>
EOF_X
cat > 'app/src/main/res/values-night/colors.xml' <<'EOF_X'
<resources>
    <color name="card">#1E2129</color>
    <color name="line">#2E323D</color>
    <color name="bg">#14161C</color>
</resources>
EOF_X
theme() {
cat > "app/src/main/res/$1/themes.xml" <<EOF_X
<resources>
    <style name="AppTheme" parent="android:Theme.Material.$2NoActionBar">
        <item name="android:colorPrimary">@color/deep</item>
        <item name="android:colorPrimaryDark">@color/deep</item>
        <item name="android:colorAccent">@color/$3</item>
        <item name="android:statusBarColor">@color/deep</item>
        <item name="android:navigationBarColor">@color/deep</item>
        <item name="android:windowBackground">@color/bg</item>
    </style>
</resources>
EOF_X
}
theme values Light. deep
theme values-night '' acc
cat > 'gradle.properties' <<'EOF_X'
org.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8
android.useAndroidX=false
android.nonTransitiveRClass=true
kotlin.code.style=official
EOF_X
