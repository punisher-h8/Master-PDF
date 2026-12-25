using System.Globalization;

namespace MasterPdfSync.App;

/// <summary>Every string the user sees, in Arabic and English.</summary>
internal static partial class UiText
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
    public static string LinkAnother => T("ربط هاتف آخر", "Link another phone");
    public static string BackToFiles => T("العودة إلى الملفات", "Back to files");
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
    /// <summary>What to say after damaged state files were set aside.</summary>
    public static string RecoveryNotice(IReadOnlyList<string> damaged) => damaged.Contains("settings.json")
        ? T("تعذّرت قراءة إعدادات البرنامج، فعاد إلى المجلد الأصلي (حُفظت نسخة من الملف التالف). إن كنت تستعمل مجلدًا آخر، فاختره من جديد بزر «تغيير المجلد».",
            "The app's settings could not be read, so it went back to the original folder (a copy of the damaged file was kept). If you used another folder, choose it again with \"Change folder\".")
        : damaged.Contains("cert.bin") || damaged.Contains("devices.json")
            ? T("تعذّرت قراءة بعض بيانات البرنامج المحفوظة، فبدأ من جديد (حُفظت نسخة من الملف التالف). اربط هواتفك مرة أخرى.",
                "Some of the app's saved data could not be read, so it started fresh (a copy of the damaged file was kept). Link your phones again.")
            : T("تعذّرت قراءة سجل المزامنة، فأُعيد بناؤه (حُفظت نسخة من الملف التالف). هواتفك ما زالت مرتبطة.",
                "The sync record could not be read, so it was rebuilt (a copy of the damaged file was kept). Your phones are still linked.");

    /// <summary>The balloon for files that arrived.</summary>
    public static string Arrived(int count, params IEnumerable<string> phones)
    {
        var from = string.Join(ListSeparator, phones.Select(InText));
        return Arabic
            ? $"{(IsFew(count) ? "وصلت" : "وصل")} {Files(count)} من {from}"
            : $"{Files(count)} arrived from {from}";
    }

    /// <summary>"3 files". In Arabic the noun follows the number.</summary>
    private static string Files(int count) => Arabic
        ? count switch
        {
            1 => "ملف واحد",
            2 => "ملفان",
            _ when IsFew(count) => $"{count} ملفات",
            _ when count % 100 >= 11 => $"{count} ملفًا",
            _ => $"{count} ملف",
        }
        : count == 1 ? "1 file" : $"{count} files";

    private static bool IsFew(int count) => count % 100 is >= 3 and <= 10;

    public static string UnknownPhone => T("هاتف", "a phone");
    public static string ListSeparator => T("، ", ", ");

    public static string OlderRunning =>
        T("أغلق نسخة Master PDF Sync الأقدم أولًا", "Close the older Master PDF Sync first");
    public static string NewerRunning => T("تعمل الآن نسخة أحدث من Master PDF Sync، فلا حاجة إلى هذه.",
        "A newer Master PDF Sync is already running, so this one is not needed.");
    /// <summary>How to end a copy that is running.</summary>
    public static string HowToClose => T("انقر بالزر الأيمن على أيقونتها بجانب الساعة واختر «خروج»، ثم شغّل هذه النسخة من جديد.",
        "Right-click its icon next to the clock and choose \"Exit\", then start this one again.");

    public static string ActionFailed => T("تعذّر تنفيذ العملية:", "That did not work:");
    public static string StartFailed => T("تعذّر تشغيل البرنامج.", "The app could not start.");
    public static string BadOption => T("خيار غير معروف أو ناقص:", "Unknown or incomplete option:");
}
