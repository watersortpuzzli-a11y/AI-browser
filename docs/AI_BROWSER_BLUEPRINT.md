# 🚀 ماسٹر بلیو پرنٹ: پروفیشنل فلیگ شپ اور مکمل خودکار AI براؤزر
**(SessionFlow Next-Gen — Active Remaining Work Tracker)**

> **اس دستاویز کا اصول:** جو فیچرز بن چکے ہیں انہیں نیچے کے "کرنے والے کام" سے ہٹا دیا گیا ہے تاکہ کوٹا یا چیٹ سیشن بدلنے پر بھی بالکل واضح رہے کہ **ابھی کون سا کام باقی ہے**۔

---

## ✅ مکمل ہو چکا (Completed — مرحلہ 1)
مندرجہ ذیل پورا پہلا مرحلہ مکمل اور ٹیسٹ ہو چکا ہے (اب باقی فہرست میں شامل نہیں):
- **پروفیشنل براؤزر کروم:** ٹیب ایڈٹ ایبل Smart Omnibox (URL، سرچ اور `@ai <task>` کمانڈ)، ٹاپ/باٹم ایڈریس بار ٹوگل، Find in Page، Reader Mode، Force Dark Mode، Share Sheet، Bookmarks & History۔
- **پروفیشنل ٹیب مینجمنٹ:** Private / Incognito ٹیبز (بغیر ہسٹری محفوظ کیے)، Pinned/Locked ٹیبز، اور ٹیب بند ہونے پر **Undo** بحالی۔
- **Ad & Popup Shield:** تھرڈ پارٹی ایڈ/ٹریکر ڈومینز کی بلاکنگ (Google/OAuth لاگ انز کو متاثر کیے بغیر) مع لائیو بلاک کاؤنٹ۔
- **Hybrid Vision + DOM + Coordinates:** `VisionMode` (Auto Quota-Saver / Always Vision / DOM Only)، اسکرین شاٹ کمپریشن، `CLICK_AT (xPct, yPct)` اور `PRESS_KEY`، ٹوکن کاؤنٹ ٹریکنگ۔
- **Cinematic Live Browser UI:** فل اسکرین لائیو براؤزر، چمکدار گلوئنگ AI ٹچ کرسر/پوائنٹر، حرف بہ حرف لائیو ٹائپنگ، فلوٹنگ لائیو اسٹیٹس کیپسول، فوری **Pause / Take Over / Resume**، اور CAPTCHA/پاسورڈ پر خودکار Human Handover۔

---

## 📋 ابھی کرنے والا باقی کام (Remaining Backlog)

### 1. پروفیشنل براؤزر کے باقی ماندہ فیچرز
- [ ] **Multi-Profile Isolation:** پرسنل اور ورک براؤزنگ سیشنز/کوکیز کو مکمل الگ پروفائلز میں رکھنا۔
- [ ] **Per-Site Permission Control:** فی ویب سائٹ Camera، Mic، Location اور Popups پر الگ اجازت لاک۔
- [ ] **Clean Offline Screen & Pull-to-Refresh:** انٹرنیٹ منقطع ہونے پر صاف آف لائن اسکرین + Retry بٹن اور سوائپ ٹو ریفریش۔
- [ ] **Omnibox Autocomplete & Site Certificate Sheet:** تاریخ/بک مارکس سے ٹائپ کرتے وقت لائیو تجاویز اور SSL لاک پر کلک کرنے پر سیکیورٹی تفصیلات۔
- [ ] **Visual Tab Grid Preview:** فہرست کے بجائے اسکرین شاٹ/کارڈ گرڈ ویو اور سوائپ ٹو کلوز۔

### 2. مرحلہ 2 — تین درجوں والا برین، Self-Healing Bridge اور Mission Memory
- [ ] **🥇 درجہ 1: Web-Session AI Bridge (مفت/سیشن انجن):**
  - براؤزر کے اندر لاگ ان شدہ AI ویب سیشن کے ذریعے روٹین سوالات و اسٹیپس نکالنا۔
  - **Human Pacing & Jitter:** اکاؤنٹ سسپنشن سے بچاؤ کے لیے قدرتی انسانی تاخیر (Smart Delay / Jitter) اور ریٹ لِمٹ گارڈ۔
  - **CAPTCHA / Limit Fallback:** چیلنج یا حد آتے ہی خودکار درجہ 2 (API) پر منتقلی۔
- [ ] **🩹 Self-Healing Adapter:** اگر AI ویب سائٹ اپنا ڈیزائن یا HTML بدل دے اور کنیکشن ٹوٹے تو درجہ 2 (API ماڈل) خودکار نیا JS اڈاپٹر جنریٹ کر کے درجہ 1 کو دوبارہ جوڑ دے۔
- [ ] **🧠 High Planner (درجہ 2) + Executor Split:** پیچیدہ کام کا پلان بڑا ماڈل بنائے اور ہلکے اسٹیپس درجہ 1 یا درجہ 3 پر چلیں۔
- [ ] **📑 Multi-Tab Agent Awareness:** AI کا نیا ٹیب کھولنا، لاگ ان پاپ اپس میں کام کرنا، اور اشتہاری ٹیب خود بند کرنا۔
- [ ] **🔁 Saved Routines (Record & Replay / Mission Cards):** کامیاب مشنز کو 1-ٹچ ری پلے کارڈز اور شیڈولر کے طور پر محفوظ کرنا۔
- [ ] **✨ Signature Pro Tools:**
  - **Highlight-to-Act:** پیج پر ٹیکسٹ سیلیکٹ کرنے پر فوری مینیو (خلاصہ، ترجمہ، فیکٹ چیک، AI عمل)۔
  - **One-Tap Data Extractor:** ویب پیج کے ٹیبلز/لسٹوں کو 1 کلک میں CSV/JSON فائل میں ڈاؤن لوڈ کرنا۔
  - **Visual X-Ray Mode:** پاور یوزرز کے لیے پیج پر کلک ایبل عناصر کے `#1, #2` بیجز دکھانے کا ٹوگل۔

### 3. مرحلہ 3 — AI Plugin Studio + Ultra-Mini Offline Model
- [ ] **🧩 Domain-Scoped JS/CSS Plugin Engine:**
  - AI کسی بھی ویب سائٹ کے لیے خود پلگ ان/یوزراسکرپٹ لکھے (اشتہارات ہٹانے، فارم بھرنے، ڈیٹا نکالنے کے لیے) تاکہ بار بار کے کام ملی سیکنڈز میں اور **بغیر API خرچ** چلیں۔
  - ہر پلگ ان کے لیے لازمی **Code & Permission Preview** گیٹ اور محفوظ ان-ایپ Script Sandbox۔
- [ ] **🥉 درجہ 3: Ultra-Light Mini Offline Model:**
  - آف لائن یا مقامی پلان عملدرآمد کے لیے انتہائی ہلکا منی ماڈل انٹیگریشن (APK سائز بڑھائے بغیر **On-Demand Downloader** یا لوکل/نیٹ ورک منی سرور برج کے ذریعے)۔

### 4. مرحلہ 4 — MCP Connectors، GitHub اور Remote Terminal
- [ ] **🔌 Remote MCP Client (HTTPS/SSE):** بیرونی ٹولز (ڈیٹا بیس، سرچ، فائلز، ورک اسپیس) سے براہِ راست جڑنے کا معیاری پروٹوکول۔
- [ ] **🐙 GitHub Repository & Plugin Importer:** GitHub سے پلگ انز اور MCP کنفیگز تلاش کر کے کوڈ ریویو کے بعد انسٹال کرنا۔
- [ ] **💻 Remote SSH / Cloud Terminal Bridge:** یوزر کے اپنے VPS یا PC سے جڑ کر اصلی Linux ٹرمینل، Python، Node.js اور Git چلانا۔

---

## 🛡️ مستقل حفاظتی اصول (Always Enforced)
1. کوئی بھی پلگ ان یا بیرونی ٹول بغیر یوزر کی منظوری کے فعال نہیں ہوگا۔
2. پاسورڈز، API کیز اور کُوکِیز انکرپٹڈ رہیں گی اور کبھی AI پرامپٹ یا لاگز میں نہیں جائیں گی۔
3. CAPTCHA، 2FA، پیمنٹ یا اکاؤنٹ تبدیلی پر AI ہمیشہ رک کر یوزر کو کنٹرول دے گا۔
4. ہر مشن پر اسٹیپس اور ٹوکن کی حد برقرار رہے گی۔
