# ZELPX Native Android foundation

This directory contains three independent Android application modules sharing one Gradle build:
- customer — com.zelpx.customer
- contractor — com.zelpx.contractor
- admin — com.zelpx.admin

Built with Kotlin, Jetpack Compose and Android SDK 36.

## Build
Use JDK 17 and Android SDK Platform 36:
```bash
gradle :customer:assembleDebug
gradle :contractor:assembleDebug
gradle :admin:assembleDebug
```

This is the native app foundation only. Authentication, Supabase data access, push messaging, and payment workflows must be integrated and tested before release. No service-role keys or payment secrets belong in the apps.
