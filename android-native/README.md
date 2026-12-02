# ZELPX Android app

This branch builds one Android application with a native role-selection screen:
- Customer → https://app.zelpx.com/customer
- Contractor → https://app.zelpx.com/contractor
- Admin → https://app.zelpx.com/admin

The existing first-party web product remains the source of truth for authentication,
authorization, profiles, leads, pricing, verification, messaging, payments, and admin
operations. Backend permissions remain mandatory; hiding a native entry point is not
an authorization boundary.

The Android shell provides the unified launcher, in-app navigation, loading feedback,
persistent WebView cookies/storage, and file selection for supported web forms. Native
push registration and native implementations of all website screens are not yet included.

## Build
Use JDK 17 and Android SDK Platform 36:
```bash
gradle :app:assembleDebug
```

Package: `com.zelpx.app`

## Google Play release checklist
Test on physical Android devices: all three role logins and role restrictions, password
recovery, session persistence, lead/account workflows, file selection, payment redirects,
external links, back navigation, rotation, app lifecycle, notification permission, and
end-to-end push delivery. A debug APK is not a Play Store release. A signed Android App
Bundle, privacy/data-safety disclosures, store assets, and final policy checks remain.
Never put Supabase service-role keys or payment secrets in the app.


## Unified Android native integration
The single `com.zelpx.app` client uses the website homepage as the shared Customer/Contractor entry point. Firebase Cloud Messaging is configured for the unified package; after a user signs in through the existing portal, the Android client forwards the authenticated Supabase access token to the existing `zelpx-fcm-call` registration function. Admin entry is intentionally excluded. Native push delivery must still be verified end-to-end against the production function and Firebase project.


Android build requested on 2026-12-02.
