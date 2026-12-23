#!/usr/bin/env python3
"""Generate Aurora Orbit (v4) design drawables for Boooo — rerunnable."""
import os
DRAW = "/home/z/my-project/apps/VideoSaver/res/drawable"
FILES = {
# ---- backgrounds ----
"bg_deep_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<layer-list xmlns:android="http://schemas.android.com/apk/res/android">
    <item><shape android:shape="rectangle"><solid android:color="#FF04060C"/></shape></item>
    <item><shape android:shape="rectangle">
        <gradient android:angle="270" android:startColor="#FF16203B" android:endColor="#0004060C"/>
    </shape></item>
</layer-list>
''',
"bg_glass_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#9915223E"/>
    <corners android:radius="22dp"/>
    <stroke android:width="1dp" android:color="#2696B4FF"/>
</shape>
''',
"bg_glass_soft_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#6618243E"/>
    <corners android:radius="18dp"/>
    <stroke android:width="1dp" android:color="#1A96B4FF"/>
</shape>
''',
"bg_orbit_core.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <gradient android:angle="315" android:startColor="#FF7C3AED" android:centerColor="#FF4F46E5" android:endColor="#FF0EA5E9"/>
    <stroke android:width="1dp" android:color="#66FFFFFF"/>
</shape>
''',
"bg_orbit_ring_outer.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#00000000"/>
    <stroke android:width="1dp" android:color="#3396B4FF" android:dashWidth="4dp" android:dashGap="5dp"/>
</shape>
''',
"bg_orbit_ring_inner.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#3315223E"/>
    <stroke android:width="1dp" android:color="#1A96B4FF"/>
</shape>
''',
"bg_orbit_badge.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#E6101930"/>
    <stroke android:width="1dp" android:color="#3F96B4FF"/>
</shape>
''',
"bg_cta_aurora.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="0" android:startColor="#FF7C3AED" android:centerColor="#FF4F46E5" android:endColor="#FF0EA5E9"/>
    <corners android:radius="26dp"/>
    <stroke android:width="1dp" android:color="#4DFFFFFF"/>
</shape>
''',
"bg_dock.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#D90C1322"/>
    <corners android:radius="30dp"/>
    <stroke android:width="1dp" android:color="#2696B4FF"/>
</shape>
''',
"bg_dock_core.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <gradient android:angle="315" android:startColor="#FF7C3AED" android:centerColor="#FF4F46E5" android:endColor="#FF0EA5E9"/>
    <stroke android:width="3dp" android:color="#FF0A0F1E"/>
</shape>
''',
"bg_input_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#B9070E1C"/>
    <corners android:radius="26dp"/>
    <stroke android:width="1dp" android:color="#3F96B4FF"/>
</shape>
''',
"bg_chip_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#9918243E"/>
    <corners android:radius="40dp"/>
    <stroke android:width="1dp" android:color="#2696B4FF"/>
</shape>
''',
"bg_chip_aurora_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <gradient android:angle="0" android:startColor="#FF7C3AED" android:centerColor="#FF4F46E5" android:endColor="#FF0EA5E9"/>
    <corners android:radius="40dp"/>
</shape>
''',
"bg_sheet_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">
    <solid android:color="#F216223E"/>
    <corners android:topLeftRadius="0dp" android:topRightRadius="0dp"
        android:bottomLeftRadius="24dp" android:bottomRightRadius="24dp"/>
    <stroke android:width="1dp" android:color="#3396B4FF"/>
</shape>
''',
"bg_icon_sel_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#337C3AED"/>
    <stroke android:width="2dp" android:color="#FF7C3AED"/>
</shape>
''',
"bg_icon_norm_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#6618243E"/>
    <stroke android:width="1dp" android:color="#39465A"/>
</shape>
''',
"bg_close_circle_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="oval">
    <solid android:color="#6618243E"/>
    <stroke android:width="1dp" android:color="#3396B4FF"/>
</shape>
''',
# ---- icons ----
"ic_home_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M4,11 L12,4 L20,11 M6,9.5 L6,20 L18,20 L18,9.5"
        android:strokeColor="#FFFFFF" android:strokeWidth="2"
        android:strokeLineCap="round" android:strokeLineJoin="round"/>
</vector>
''',
"ic_globe_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M12,4 A8,8 0 1,0 12,20 A8,8 0 1,0 12,4 M4,12 L20,12 M12,4 C9.5,7 9.5,17 12,20 C14.5,17 14.5,7 12,4"
        android:strokeColor="#9FC2FF" android:strokeWidth="1.8"
        android:strokeLineCap="round"/>
</vector>
''',
"ic_folder_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M4,7 C4,5.9 4.9,5 6,5 L10,5 L12,7.5 L18,7.5 C19.1,7.5 20,8.4 20,9.5 L20,17 C20,18.1 19.1,19 18,19 L6,19 C4.9,19 4,18.1 4,17 Z"
        android:strokeColor="#8FE8C2" android:strokeWidth="1.9"
        android:strokeLineCap="round" android:strokeLineJoin="round"/>
</vector>
''',
"ic_gear_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M12,8.8 A3.2,3.2 0 1,0 12,15.2 A3.2,3.2 0 1,0 12,8.8 M12,4.5 L12,3 M12,21 L12,19.5 M19.5,12 L21,12 M3,12 L4.5,12 M17.3,6.7 L18.3,5.7 M5.7,18.3 L6.7,17.3 M17.3,17.3 L18.3,18.3 M5.7,5.7 L6.7,6.7"
        android:strokeColor="#A6B8FF" android:strokeWidth="1.9"
        android:strokeLineCap="round"/>
</vector>
''',
"ic_person_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M12,5 A3.4,3.4 0 1,0 12,11.8 A3.4,3.4 0 1,0 12,5 M5,20 C5,16 8,13.6 12,13.6 C16,13.6 19,16 19,20"
        android:strokeColor="#DCE7F5" android:strokeWidth="1.9"
        android:strokeLineCap="round"/>
</vector>
''',
"ic_link_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M10,13.5 A3.5,3.5 0 0,0 15,13.5 L18.5,10 A3.5,3.5 0 0,0 13.5,5 L12,6.5 M14,10.5 A3.5,3.5 0 0,0 9,10.5 L5.5,14 A3.5,3.5 0 0,0 10.5,19 L12,17.5"
        android:strokeColor="#8FA3CF" android:strokeWidth="1.9"
        android:strokeLineCap="round"/>
</vector>
''',
"ic_clipboard_v4.xml": '''<?xml version="1.0" encoding="utf-8"?>
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="24dp" android:height="24dp"
    android:viewportWidth="24" android:viewportHeight="24">
    <path android:pathData="M7,4 L17,4 C18.1,4 19,4.9 19,6 L19,19 C19,20.1 18.1,21 17,21 L7,21 C5.9,21 5,20.1 5,19 L5,6 C5,4.9 5.9,4 7,4 M10,4.5 L10,3.8 C10,2.8 10.8,2 11.8,2 L12.2,2 C13.2,2 14,2.8 14,3.8 L14,4.5 M9,11 L15,11 M9,14.5 L15,14.5"
        android:strokeColor="#FFFFFF" android:strokeWidth="1.8"
        android:strokeLineCap="round"/>
</vector>
''',
}
for name, content in FILES.items():
    with open(os.path.join(DRAW, name), "w", encoding="utf-8") as f:
        f.write(content)
print("wrote", len(FILES), "drawables to", DRAW)
