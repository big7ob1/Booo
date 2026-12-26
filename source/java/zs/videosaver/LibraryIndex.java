package zs.videosaver;

/**
 * v6.5 — on-device library intelligence (#6 of the architecture list).
 *
 * Two jobs, both fully local (nothing ever leaves the phone):
 *
 * 1. ARABIC-AWARE SEARCH. Query and filenames are normalized the way real
 *    people type: diacritics stripped, tatweel removed, alef/ya/ta-marbuta
 *    unified, hamza seats folded, latin lowercased. Match = every query
 *    token appears in the file name (order-free, instant, in-memory).
 *
 * 2. RULE-BASED CATEGORY TAGS. Filename keywords (Arabic + English) map the
 *    file into one of eight everyday buckets — cooking, sports, music,
 *    education, comedy, tech, religion, other. Honest engineering note:
 *    this is a keyword rules engine over metadata, not ML vision — it runs
 *    in microseconds, needs no model download, and catches what the file
 *    name says, which is exactly what platform files carry (video titles).
 */
public final class LibraryIndex {

    private LibraryIndex() {}

    // ==================== Arabic-aware normalization ====================

    /** Fold a string into its canonical search form (AR + EN). */
    public static String norm(String s) {
        if (s == null) return "";
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            // strip harakat + tatweel + punctuation glues
            if ((ch >= 0x064B && ch <= 0x065F) || ch == 0x0670 || ch == 0x0640
                    || ch == '_' || ch == '-' || ch == '.' || ch == ','
                    || ch == '(' || ch == ')' || ch == '[' || ch == ']') continue;
            if (ch == 'أ' || ch == 'إ' || ch == 'آ' || ch == 'ٱ') ch = 'ا';
            else if (ch == 'ى') ch = 'ي';
            else if (ch == 'ة') ch = 'ه';
            else if (ch == 'ؤ') ch = 'و';
            else if (ch == 'ئ') ch = 'ي';
            else if (ch >= 'A' && ch <= 'Z') ch = (char) (ch + 32);
            b.append(ch);
        }
        return b.toString().replaceAll("\\s+", " ").trim();
    }

    /** Every query token must appear in the normalized haystack. */
    public static boolean match(String name, String query) {
        String hay = norm(name);
        String q = norm(query);
        if (q.length() == 0) return true;
        for (String tok : q.split("\\s+")) {
            if (tok.length() > 0 && !hay.contains(tok)) return false;
        }
        return true;
    }

    // ==================== category tags ====================

    public static final String[] TAGS = {"all", "cooking", "sports", "music",
            "education", "comedy", "tech", "religion", "other"};

    private static final String[][] KEYWORDS = {
            // tag, arabic keywords, english keywords
            {"cooking", "طبخ وصفه وصفة حلويات كيك معجنات مطبخ اكل غذاء سلطة عصير حلى خبز سمك لحم فراخ دجاج",
                    "recipe cooking food cake dessert kitchen bake bread meal yummy chef"},
            {"sports", "كورة كره رياضه رياضة ماتش مباراه مباراة لياقه لياقة جيم تمرين هدف لعب فريق",
                    "football soccer sport workout gym fitness training goal match cricket"},
            {"music", "اغنيه اغنية كليب موسيقي موسيقى غناء راب نغمه لحن طرب كلام فن معزوفة",
                    "song music clip official remix rap cover concert album beat dance"},
            {"education", "شرح درس محاضره محاضرة تعليم مذاكره مذاكرة مراجعه مراجعة امتحان ملخص درس رياضيات كيمياء فيزياء",
                    "tutorial lesson lecture course learn study exam explained howto guide class school"},
            {"comedy", "كوميدي ضحك مضحك هبل نكت هزل فوازير تشاتشواه سكاتش موقف مضحك",
                    "funny comedy prank laugh meme lol vines humor sketch"},
            {"tech", "تقنيه تقنية موبايل هاتف ايفون اندرويد كمبيوتر برمجه برمجة سيوبر سكيورتي تعديل تطبيق",
                    "tech phone iphone android laptop code programming review unboxing gadget app"},
            {"religion", "قران قرآن تلاوه تلاوة دعاء ذكر سوره سورة شيخ خطبه خطبة محاضره دينيه اسلام اسلاميات رمضان صلاه صلاة",
                    "quran koran recitation dua surah sheikh lecture islamic ramadan prayer nasheed"}
    };

    /**
     * Category tag for a file: normalized keyword hits over the display name
     * (audio and video only — images rarely carry a meaningful title).
     */
    public static String tag(String name, String mime) {
        if (mime == null) return "other";
        boolean media = mime.startsWith("video") || mime.startsWith("audio");
        if (!media) return "other";
        String n = " " + norm(name) + " ";
        for (String[] rule : KEYWORDS) {
            for (String kw : (rule[1] + " " + rule[2]).split("\\s+")) {
                if (kw.length() < 3) continue;
                if (n.contains(norm(kw))) return rule[0];
            }
        }
        return "other";
    }

    /** Arabic label of a tag key. */
    public static String label(String tag) {
        switch (tag) {
            case "cooking": return "طبخ";
            case "sports": return "رياضة";
            case "music": return "أغاني";
            case "education": return "تعليم";
            case "comedy": return "كوميدي";
            case "tech": return "تقنية";
            case "religion": return "دين";
            case "other": return "أخرى";
            default: return "الكل";
        }
    }
}
