# استوديو الكود الذكي — دليل الإعداد والنشر والاختبار اليدوي

## 1. إعداد تطبيق GitHub OAuth App
1. انتقل إلى **GitHub Settings → Developer settings → OAuth Apps → New OAuth App**.
2. أدخل البيانات التالية:
   - **Application name**: `استوديو الكود الذكي`
   - **Homepage URL**: رابط صفحة التطبيق أو نطاق الـ Worker الخاص بك (`https://smart-code-studio-proxy.<subdomain>.workers.dev`).
   - **Authorization callback URL**:
     `https://smart-code-studio-proxy.<subdomain>.workers.dev/auth/github/callback`
3. احفظ التطبيق وانسخ **Client ID** وأنشئ **Client Secret**.
4. الصلاحيات المستخدمة في التطبيق بأدنى حد: `repo` و `user:email`.

---

## 2. إعداد ونشر وسيط Cloudflare Worker للأسرار
1. ثبّت Wrangler وسجّل الدخول:
   ```bash
   npm install -g wrangler
   wrangler login
   ```
2. انتقل إلى مجلد `cloudflare-worker/` واضبط الأسرار (ممنوع وضع أي سر في كود العميل):
   ```bash
   cd cloudflare-worker
   wrangler secret put GITHUB_CLIENT_ID
   wrangler secret put GITHUB_CLIENT_SECRET
   # اختياري إذا رغبت بتمرير نموذج DeepSeek عبر الوسيط:
   wrangler secret put LLM_API_KEY
   ```
3. عدّل `ALLOWED_ORIGINS` في `wrangler.toml` لتشمل نطاقاتك المسموحة فقط.
4. انشر الوسيط:
   ```bash
   wrangler deploy
   ```
5. افتح قائمة التطبيق الجانبية ← **الإعدادات** وأدخل رابط الـ Worker المنشور (مثال: `https://smart-code-studio-proxy.yourname.workers.dev`).

---

## 3. التغليف عبر Capacitor / سطح المكتب
- التطبيق مبني بلغة **Kotlin + Jetpack Compose** للأندرويد أصالةً.
- لتغليف واجهة ويب عبر Capacitor أو استخدام نفس وسيط Cloudflare Worker في تطبيق ويب/سطح مكتب:
  1. اربط واجهة الويب بنفس نقاط النهاية في `cloudflare-worker/worker.js` (`/auth/github/start`, `/auth/github/exchange`, `/models`, `/chat/completions`).
  2. أضف `capacitor://localhost` أو `http://localhost` في `ALLOWED_ORIGINS`.
  3. استخدم `npx cap add android && npx cap sync && npx cap open android` عند بناء حزمة Capacitor.

---

## 4. قائمة الاختبار اليدوي (Manual QA Checklist)
- [ ] **هوية Google المستقلة**: تسجيل الدخول بحساب Google عبر Credential Manager ثم التأكد من أن حساب GitHub لا يُربط تلقائياً.
- [ ] **ربط GitHub بزر واحد**: الضغط على «ربط GitHub»، إتمام OAuth عبر المتصفح، العودة التلقائية عبر `smartcodestudio://oauth/callback`، وظهور بطاقة الحساب (الصورة، الاسم، `@username`، البريد الأساسي)، وزر قطع الاتصال.
- [ ] **إنشاء مستودع جديد**: تجربة الإنشاء اليدوي + خيار «دعه يقترح» مع خيارات README، `.gitignore`، الرخصة، المواضيع، قوالب Issues، Actions CI، وGitHub Pages.
- [ ] **اختيار مستودع موجود وفحصه التلقائي**: البحث والفلترة (خاص/عام)، اختيار الفرع، ثم التحقق من توليد **تقرير الحالة** التلقائي (المحتوى، نقاط القوة، المشاكل، الاقتراحات).
- [ ] **بث الردود والتفكير وأدوات الوكيل**: إرسال مهمة، التحقق من شريط الحالة الحي وعدّاد التوكنات وزر الإيقاف، وقسم «تفكير النموذج» القابل للطي.
- [ ] **أمان الفروع والفروقات والتراجع**: التأكد من الكتابة افتراضياً على فرع جديد ثم فتح Pull Request، وعرض الفروقات الملوّنة قبل/بعد، وعمل زر التراجع، وظهور حوار تأكيد قبل الحذف الجماعي أو إعادة كتابة ملف كامل.
- [ ] **فحص `/models` والبحث الفوري**: التحقق من التحذير عند إدخال اسم نموذج غير موجود في `/models`، والتحقق من عرض مصادر بحث Google عند تفعيل Search Grounding.
- [ ] **المظهر وحفظ المحادثات**: التبديل بين الداكن والفاتح والألوان، اختيار صورة خلفية، وإغلاق التطبيق وإعادة فتحه للتأكد من مزامنة المحادثات والإعدادات عبر Firestore.

---

## 5. البناء التلقائي وتحميل ملف APK عبر GitHub Actions
تمت إضافة ملف سير العمل `.github/workflows/android-ci.yml` ليعمل تلقائياً عند كل `push` أو `pull_request` أو يدوياً عبر زر **Run workflow**:
1. ادفع المشروع إلى مستودعك على GitHub (تأكد من وجود `debug.keystore.base64` و`.github/workflows/android-ci.yml`).
2. **لتفعيل تسجيل Google الحقيقي وFirestore وFirebase AI Gemini في نسخة GitHub Actions:**
   - افتح ملف `app/google-services.json` داخل AI Studio وانسخ محتواه بالكامل.
   - في مستودعك على GitHub انتقل إلى **Settings ← Secrets and variables ← Actions ← New repository secret**.
   - أنشئ Secret باسم `GOOGLE_SERVICES_JSON` والصق فيه محتوى الملف ثم احفظه (أو نزّل ملف الـ APK مباشرة من قائمة **Generate APK** داخل AI Studio).
   - ملاحظة: يبقى توقيع Google Sign-In مرتبطاً ببصمة SHA-1 لملف `debug.keystore` المُستخدم في التهيئة، لذا حافظ على `debug.keystore.base64` في المستودع.
3. انتقل إلى تبويب **Actions ← Android CI & APK Build** في المستودع على GitHub.
4. سيعمل المسار على خطوتين أساسيتين:
   - فحص وتشغيل اختبارات `cloudflare-worker/worker.test.mjs`.
   - فك تشفير `debug.keystore.base64`، استعادة `app/google-services.json` من Secret، تشغيل `:app:testDebugUnitTest`، وبناء ملف `app-debug.apk` عبر `:app:assembleDebug`.
5. بعد ظهور علامة النجاح الخضراء، نزّل الملف من قسم **Artifacts ← SmartCodeStudio-debug-apk** وثبّته على هاتفك الأندرويد.
6. لنشر ملف APK مباشرة في صفحة **Releases**، شغّل الـ workflow يدوياً مع تفعيل خيار `publish_release` أو ادفع وسماً يبدأ بـ `v` (مثل `v1.0.0`).
