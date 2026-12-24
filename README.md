# ស្ទូឌីយោខ្មែរ AI — Android APK & Auto-Update

Android APK សម្រាប់ **ស្ទូឌីយោសម្លេងខ្មែរ AI (Google AI Studio TTS)** ដែលគាំទ្រការ **Auto-Update ២ របៀប**៖

1. **OTA Web Auto-Update (រហ័សបំផុត — មិនបាច់ដំឡើង APK ឡើងវិញ):**
   - ពេលអ្នកកែកូដក្នុង `web/index.html` រួច `git push` ឡើង GitHub
   - ពេលបើកកម្មវិធីលើទូរស័ព្ទ វានឹងទាញកូដ `web/index.html` ថ្មីមករក្សាទុកក្នុងទូរស័ព្ទ និង Reload ដោយស្វ័យប្រវត្តិ!
2. **APK Self-Update (GitHub Actions + Releases):**
   - រាល់ពេលអ្នក push កូដចូល branch `main` នោះ GitHub Actions (`.github/workflows/build-apk.yml`) នឹង Build APK ថ្មី និង update `version.json` ដោយស្វ័យប្រវត្តិ។
   - បើ `versionCode` ថ្មីធំជាងកំណែក្នុងទូរស័ព្ទ កម្មវិធីនឹងសួរឱ្យទាញយក និងដំឡើង APK ថ្មី។

## របៀបដំណើរការ Auto-Update (៣ ជំហាន)

1. បង្កើត Repository មួយលើ GitHub រួច push folder `khmer-tts-app` ទៅ branch `main`។
2. *(ណែនាំ)* ដាក់ Signing Keystore ជា GitHub Secret ដើម្បីឱ្យ APK ថ្មីៗអាច update ពីលើ APK ចាស់បានដោយមិនបាច់លុប៖
   - `KEYSTORE_BASE64`: `base64 -w0 android/keystore/release.jks`
   - `KEYSTORE_PASS`, `KEY_ALIAS`, `KEY_PASS`
3. ដំឡើង APK លើទូរស័ព្ទ → បើកផ្ទាំង **កំណត់ & Model** → ផ្នែក **Auto Update កម្មវិធី (OTA & APK)** → បញ្ចូល URL:
   ```
   https://raw.githubusercontent.com/YOUR_USERNAME/YOUR_REPO/main/version.json
   ```
   *(ឬបញ្ចូល URL ផ្ទាល់នៃ `web/index.html` ក៏បាន!)* → ចុច **រក្សាទុក URL**។

## របៀប Build APK ដោយខ្លួនឯង (Local)

```bash
chmod +x build-apk.sh
./build-apk.sh
```

ឯកសារ APK នឹងចេញនៅ `dist/khmer-ai-tts-studio.apk`។
