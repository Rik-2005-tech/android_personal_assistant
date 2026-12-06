# Ultimate AI Personal Assistant — Native Android App (Kotlin & Jetpack Compose)

**Homingo Hack Days submission** — An advanced, autonomous, multi-modal **Android Personal Assistant** built natively in Kotlin and Jetpack Compose. It combines deep Android device integration, real-time context synchronization, multi-step LLM function calling (powered by Google Gemini), and universal file management & generation.

---

## What the Project Does

1. **Autonomous Gemini Agent (Function Calling)**
   - Uses **Google Gemini 2.5 Flash** with 37+ native tool declarations.
   - Multi-step reasoning loops (up to 10 steps per request) to chain together file searches, contact lookups, email syncing, calendar scheduling, and device actions.
   - Secure human-in-the-loop confirmation guardrails for sensitive actions (`send_email`, `send_sms`, `delete_file`, `place_call`, `call_emergency_sos`, etc.).

2. **Universal File Manager & AI Generator**
   - Search, read, open, share, rename, move, and delete any file type (`.pdf`, `.docx`, `.xlsx`, `.pptx`, `.tex`, images, audio, video, text, CSV, JSON, HTML).
   - AI generation of rich documents, LaTeX research papers (`.tex`), reports, and media files.

3. **Smart Communication & Daily Briefings**
   - Automatic background syncing of contacts, SMS messages, and Gmail inbox.
   - Real-time scoring of incoming SMS and emails to highlight urgent messages.
   - One-tap daily briefing combining unread important items, upcoming calendar events, open tasks, and health metrics.
   - **Google Meet Scheduling**: Automatically creates Google Calendar events, sets 10-minute prior meeting alarms, and emails/texts join links to participants.

4. **24/7 Screen Context & Floating AI Bubble**
   - Floating overlay (`✦ AI` bubble) allowing users to query the assistant from inside any app on their phone.
   - Accessibility service integration for reading visible screen text and performing on-screen taps/navigation.

5. **Health & Wellness Tracking**
   - Hydration logging, medication reminders, vital signs logging, step counting, and 1-tap Emergency SOS calling.

---

## AI Tools, Models & Libraries Used

- **AI Models & Backends**:
  - **Google Gemini 2.5 Flash** (Primary Agent with native Function Calling)
  - **Groq API** (`openai/gpt-oss-120b` compatible support)
  - **OpenRouter API** (`openrouter/free` support)
  - **Ollama** (Local on-device / local network LLM support e.g. Llama 3.2 / Gemma)
- **Android & Jetpack Libraries**:
  - **Jetpack Compose & Material 3** (Modern declarative UI & animations)
  - **Android AccessibilityService API** (Screen context extraction & UI automation)
  - **SpeechRecognizer & TextToSpeech** (Voice commands & voice feedback)
  - **Storage Access Framework & FileProvider** (Universal file handling & sharing)

---

## How to Install & Run

1. Open the `android_personal_assistant` folder in **Android Studio** (Koala / Iguana or newer).
2. Allow Gradle to sync dependencies.
3. Connect your Android phone (with **USB Debugging** enabled) or start an Android Emulator (API 26+).
4. Click **Run** (`Shift + F10`) to build and install the APK on your device.
5. When the app opens, grant the requested permissions (Contacts, SMS, Storage, Notifications, Accessibility & Overlay for the floating bubble).
6. *(Optional)* Enter your **Gemini API Key** in the **API Keys** or **Compose** tab to unlock full autonomous agentic capabilities.

**Note on sideloading:** The APK is not distributed via the Play Store, so installing it directly on a device may show a Play Store warning bubble ("Google Play Protect" / app not recognized). This is expected for unsigned or locally built apps — tap "Install anyway" / "More details" → "Install anyway" to proceed, then grant the requested permissions when the app opens.

---

## Submission Notes

This repository is part of the **Homingo Hack Days** submission. The demo video link can be found in the hackathon submission form at hackathon.homingo.co.in/me.
