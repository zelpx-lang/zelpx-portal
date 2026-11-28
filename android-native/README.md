# ZELPX Android clients

Three separate Android packages load the corresponding first-party ZELPX browser application:
- Customer: `https://app.zelpx.com/customer`
- Contractor: `https://app.zelpx.com/contractor`
- Admin: `https://app.zelpx.com/admin`

The browser application remains the source of truth for authentication, role checks,
profiles, lead workflows, pricing, verification, payments, and admin operations.
The Android client provides a native app container with WebView, persistent web
cookies/storage, in-app navigation, progress feedback, and file selection for web forms.
This avoids maintaining a second, divergent implementation of business rules.

## Build
Use JDK 17 and Android SDK Platform 36:
```bash
gradle :customer:assembleDebug
gradle :contractor:assembleDebug
gradle :admin:assembleDebug
```

## Release checks
Before publishing, test each app on real Android devices: sign-in/sign-out, password
recovery, account role restrictions, all primary workflows, external links, file chooser,
back navigation, payment redirects, and notification behavior. Android WebView push
behavior must be validated separately; native Firebase messaging services are not a
substitute for a verified end-to-end notification flow.

Only trusted HTTPS ZELPX hosts are kept inside the app. Other web links open externally.
No Supabase service-role keys or payment secrets belong in the Android apps.
