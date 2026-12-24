# ស្ទូឌីយោសម្លេងខ្មែរ AI (Khmer AI Voice Studio)

Google AI Studio TTS Web App & Android APK for Khmer — 30 prebuilt studio voices (14 female, 16 male), Extended Voice Library, Multi-Speaker Dialogue, inline vocal tags, style controls, waveform visualizer, and WAV download.

- **Web (GitHub Pages):** https://neasrey453-rgb.github.io/khmer-ai-voice-studio/
- **Android APK (Latest Release):** https://github.com/neasrey453-rgb/khmer-ai-voice-studio/releases/latest/download/khmer-ai-tts-studio.apk
- **Auto-Update Manifest:** `https://raw.githubusercontent.com/neasrey453-rgb/khmer-ai-voice-studio/main/version.json`

## របៀប Auto-Update (រួចរាល់ស្រាប់!)

APK មាន **Update URL ជាប់មកស្រាប់** (`default_update_url`) មិនបាច់បញ្ចូលដោយដៃទេ៖

1. **កែ UI / អត្ថបទ / មុខងារ JS → កែ `index.html` រួច Push (ឬកែផ្ទាល់លើ GitHub)**
   - GitHub Pages Update ភ្លាម!
   - GitHub Actions Update `webHash` ក្នុង `version.json` ដោយ **រក្សា `versionCode` ដដែល**
   - ពេលបើក APK លើទូរស័ព្ទ → ទាញកូដ `index.html` ថ្មីស្ងាត់ៗ & Reload **មិនបាច់ដំឡើង APK ឡើងវិញ**!
2. **កែ Icon / Permission / Java → កែក្នុង `android/` រួច Push**
   - GitHub Actions បង្កើន `versionCode` ស្វ័យប្រវត្តិ, Build APK ថ្មី, ហើយបង្ហោះឡើង Releases
   - ពេលបើក APK លើទូរស័ព្ទ → លោតសួរឱ្យចុច **ទាញយក & ដំឡើង**!
3. **បើកែកូដច្រឡំខូច:** ចូល **កំណត់ & Model** → ចុច **ត្រឡប់កំណែដើម**។

## Build APK ដោយខ្លួនឯង (Local)

```bash
chmod +x build-apk.sh
./build-apk.sh
```
