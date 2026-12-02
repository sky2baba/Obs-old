# OBS Studio APK — GitHub Cloud Build (मोबाइल से)

यह पैकेज आपके मौजूदा Android project को GitHub Actions के cloud runner पर build करने के लिए तैयार किया गया है। ZIP में source project और workflow दोनों शामिल हैं।

## 1) GitHub पर खाली repository बनाएं
1. https://github.com/new खोलें।
2. Repository name `obs-studio-android` रख सकते हैं।
3. Public या Private चुनें।
4. README / .gitignore / license auto-create न करें; खाली repository बनाएं।

## 2) ZIP अपलोड करें
1. GitHub repository में **Add file → Upload files** खोलें।
2. `obs-studio-cloud-build.zip` फाइल अपलोड करें और Commit changes करें।

## 3) GitHub Actions workflow बनाएं
1. Repository में **Add file → Create new file** खोलें।
2. Filename में बिल्कुल यह path लिखें: `.github/workflows/android-apk.yml`
3. इस ZIP के `GITHUB_WORKFLOW_COPY.yml` की पूरी सामग्री खोलकर उसमें paste करें।
4. Commit changes करें।

> Workflow source ZIP को खुद extract करके APK build करेगा। अगर ZIP की जगह extracted source files सीधे repository में upload की जाएँ, तो भी यही workflow उन्हें build कर सकता है।

## 4) APK डाउनलोड करें
1. Repository के **Actions** tab में `Build Android APK` खोलें।
2. Run पूरा होने तक प्रतीक्षा करें।
3. सफल run खोलें → नीचे **Artifacts** → `OBS-Studio-debug-APK` डाउनलोड करें।
4. डाउनलोड की हुई artifact ZIP extract करें और `app-debug.apk` फोन में install करें।

## Build की सीमाएँ / जरूरी जानकारी
- यह मौजूदा source code का debug APK बनाता है। यह आपके बड़े Final Development Prompt के सभी नए features अपने-आप implement नहीं करता।
- मूल ZIP में Gradle wrapper scripts/JAR और `debug.keystore` नहीं थे। Workflow Gradle 9.3.1 को cloud runner पर install करता है और Android के standard generated debug signing का उपयोग करता है।
- `app/build.gradle.kts` में केवल custom debug-keystore dependency हटाई गई है। Release signing configuration और बाकी source/UI files नहीं बदली गई हैं।
- इस runtime में internet/Android SDK उपलब्ध न होने के कारण मैं यहाँ वास्तविक Gradle build और APK install test नहीं कर सका। GitHub Actions का result वास्तविक build validation देगा।
- यदि Actions build fail हो, तो उस run का error/log भेजें; उसी error के आधार पर project ठीक करेंगे।

## APK output path
`app/build/outputs/apk/debug/app-debug.apk`
