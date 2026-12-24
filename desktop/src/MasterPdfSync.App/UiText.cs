using System.Globalization;

namespace MasterPdfSync.App;

/// <summary>Every string the user sees, in Arabic and English.</summary>
internal static class UiText
{
    public static bool Arabic { get; set; } = CultureInfo.CurrentUICulture.TwoLetterISOLanguageName == "ar";

    private static string T(string arabic, string english) => Arabic ? arabic : english;

    public const string AppName = "Master PDF Sync";

    // The Windows region may use another calendar, so dates are not formatted with it. Both of these
    // cultures use the Gregorian one and Western digits.
    private static CultureInfo Dates => CultureInfo.GetCultureInfo(Arabic ? "ar-EG" : "en-US");

    public static string Time(DateTimeOffset when) => when.ToLocalTime().ToString("t", Dates);
    public static string DateAndTime(DateTimeOffset when) => when.ToLocalTime().ToString("g", Dates);

    public static string ScanHint => T("امسح هذا الرمز من تطبيق Master PDF: الإعدادات ← ربط بالكمبيوتر",
        "Scan this code from the Master PDF app: Settings → Link to computer");
    public static string CodeExpires => T("ينتهي الرمز في {0}", "Code expires at {0}");
    public static string NewCode => T("رمز جديد", "New code");
    public static string Waiting => T("بانتظار الهاتف…", "Waiting for phone…");
    public static string LastSync => T("آخر مزامنة: {0} من {1}", "Last sync: {0} from {1}");
    public static string FirewallHint => T("إن لم يتصل الهاتف، اسمح للبرنامج في جدار حماية ويندوز على الشبكات الخاصة",
        "If the phone cannot connect, allow the app through Windows Firewall on private networks");
    public static string Devices => T("الهواتف المرتبطة", "Linked phones");
    public static string NoDevices => T("لا توجد هواتف مرتبطة", "No linked phones yet");
    public static string Unlink => T("إلغاء الربط", "Unlink");
    public static string Autostart => T("التشغيل مع بدء ويندوز", "Start with Windows");
    public static string OpenFolder => T("فتح المجلد", "Open folder");

    public static string OpenWindow => T("فتح النافذة", "Open window");
    public static string OpenFilesFolder => T("فتح مجلد Master PDF", "Open Master PDF folder");
    public static string Pause => T("إيقاف المزامنة", "Pause sync");
    public static string Resume => T("استئناف المزامنة", "Resume sync");
    public static string Exit => T("خروج", "Exit");

    public static string Starting => T("جارٍ تشغيل المزامنة…", "Starting sync…");
    public static string Paused => T("المزامنة متوقفة", "Sync is paused");
    public static string NoNetwork => T("الكمبيوتر غير متصل بشبكة محلية", "This computer is not on a local network");
    public static string PortsBusy => T(
        "تعذّر تشغيل المزامنة: المنافذ من 53317 إلى 53327 غير متاحة. أغلق البرنامج الذي يستعملها ثم اختر «استئناف المزامنة» من أيقونة البرنامج.",
        "Sync could not start: ports 53317 to 53327 are not available. Close the program using them, then choose \"Resume sync\" from the tray icon.");
    public static string SyncFailed => T("تعذّر تشغيل المزامنة:", "Sync could not start:");
    public static string Recovered => T(
        "تعذّرت قراءة بعض بيانات البرنامج المحفوظة، فبدأ من جديد (حُفظت نسخة من الملف التالف). اربط هواتفك مرة أخرى.",
        "Some of the app's saved data could not be read, so it started fresh (a copy of the damaged file was kept). Link your phones again.");

    public static string OneFileArrived => T("وصل ملف واحد من {0}", "1 file arrived from {0}");
    public static string FilesArrived => T("وصل {0} ملفات من {1}", "{0} files arrived from {1}");
    public static string ListSeparator => T("، ", ", ");

    public static string ActionFailed => T("تعذّر تنفيذ العملية:", "That did not work:");
    public static string StartFailed => T("تعذّر تشغيل البرنامج.", "The app could not start.");
    public static string BadOption => T("خيار غير معروف أو ناقص:", "Unknown or incomplete option:");
}
