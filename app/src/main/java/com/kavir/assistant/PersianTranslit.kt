package com.kavir.assistant

/**
 * Turns Persian text into Latin spelling that an English voice can pronounce, so the assistant can
 * speak Persian with no extra voice installed. It sounds accented: Persian writing leaves out the
 * short vowels, so common words come from a built-in dictionary and the rest are guessed by rules.
 */
object PersianTranslit {
    private val dictionary: Map<String, String> = mapOf(
        "سلام" to "salaam", "بله" to "bale", "نه" to "na", "نخیر" to "nakheyr", "باشه" to "baashe",
        "ممنون" to "mamnoon", "خواهش" to "khaahesh", "می" to "mi", "نمی" to "nemi", "من" to "man",
        "تو" to "to", "او" to "u", "ما" to "maa", "شما" to "shomaa", "آنها" to "aanhaa", "این" to "in",
        "آن" to "aan", "که" to "ke", "را" to "raa", "رو" to "ro", "به" to "be", "با" to "baa",
        "از" to "az", "در" to "dar", "تا" to "taa", "برای" to "baraaye", "و" to "va", "یا" to "yaa",
        "هم" to "ham", "هر" to "har", "چه" to "che", "چی" to "chi", "چند" to "chand", "چطور" to "chetor",
        "کجا" to "kojaa", "کی" to "key", "کدام" to "kodaam", "اگر" to "agar", "ولی" to "vali",
        "اما" to "amaa", "است" to "ast", "نیست" to "nist", "شد" to "shod", "شده" to "shode",
        "شود" to "shavad", "دارد" to "daarad", "دارم" to "daaram", "ندارم" to "nadaaram",
        "دارید" to "daarid", "ندارید" to "nadaarid", "داری" to "daari", "هست" to "hast", "بود" to "bood",
        "باشد" to "baashad", "کرد" to "kard", "کن" to "kon", "کنید" to "konid", "کردم" to "kardam",
        "کنم" to "konam", "بگو" to "begu", "بگویید" to "beguyid", "بزن" to "bezan", "بزنید" to "bezanid",
        "بگیر" to "begir", "بگیرید" to "begirid", "بده" to "bede", "بدهید" to "bedahid",
        "بخوان" to "bekhaan", "بنویس" to "benevis", "بنویسم" to "benevisam", "ساعت" to "saat",
        "دقیقه" to "daghighe", "ثانیه" to "saaniye", "روز" to "rooz", "امروز" to "emrooz",
        "فردا" to "fardaa", "الان" to "alaan", "حالا" to "haalaa", "پیام" to "payaam",
        "پیامک" to "payaamak", "تماس" to "tamaas", "زنگ" to "zang", "مخاطب" to "mokhaatab",
        "برنامه" to "barnaame", "باز" to "baaz", "بسته" to "baste", "روشن" to "roshan",
        "خاموش" to "khaamoosh", "صدا" to "sedaa", "زیاد" to "ziyaad", "کم" to "kam",
        "بیشتر" to "bishtar", "کمتر" to "kamtar", "آهنگ" to "aahang", "موزیک" to "moozik",
        "عکس" to "aks", "دوربین" to "doorbin", "فیلم" to "film", "یادداشت" to "yaaddaasht",
        "یادآوری" to "yaadaavari", "تایمر" to "taymer", "آلارم" to "aalaarm", "تنظیم" to "tanzim",
        "تنظیمات" to "tanzimaat", "لغو" to "laghv", "ارسال" to "ersaal", "ذخیره" to "zakhire",
        "حذف" to "hazf", "پاک" to "paak", "نام" to "naam", "اسم" to "esm", "پیدا" to "peydaa",
        "نکردم" to "nakardam", "نتوانستم" to "natavaanestam", "متوجه" to "motevajjeh",
        "نشدم" to "nashodam", "متأسفم" to "moteasefam", "دوباره" to "dobaare", "لطفاً" to "lotfan",
        "لطفا" to "lotfan", "خوب" to "khoob", "خوبم" to "khoobam", "چطوره" to "chetore", "کمک" to "komak",
        "بعد" to "bad", "قبل" to "ghabl", "بعدی" to "badi", "قبلی" to "ghabli", "موقعیت" to "mogheiyat",
        "مسیر" to "masir", "مسیریابی" to "masiryaabi", "نقشه" to "naghshe", "باتری" to "baatri",
        "درصد" to "darsad", "شارژ" to "shaarj", "اینترنت" to "internet", "وای" to "vaay", "فای" to "faay",
        "بلوتوث" to "blootooth", "حالت" to "haalat", "بی" to "bi", "لرزش" to "larzesh", "عادی" to "aadi",
        "خداحافظ" to "khodaahaafez", "فعال" to "faal", "غیرفعال" to "gheyr e faal", "دسترسی" to "dastresi",
        "اجازه" to "ejaaze", "گوشی" to "gooshi", "جدید" to "jadid", "هستم" to "hastam", "هستید" to "hastid",
        "آخرین" to "aakharin", "جواب" to "javaab", "انگلیسی" to "engelisi", "فارسی" to "faarsi",
        "دستور" to "dastoor", "دستورها" to "dastoorhaa", "کویر" to "kavir", "یک" to "yek", "دو" to "do",
        "سه" to "se", "چهار" to "chahaar", "پنج" to "panj", "شش" to "shesh", "هفت" to "haft",
        "هشت" to "hasht", "ده" to "dah", "دقیق" to "daghigh", "گوش" to "goosh",
        "دادن" to "daadan", "حال" to "haal", "بیدار" to "bidaar", "بخواب" to "bekhaab", "نیم" to "nim",
        "ربع" to "rob", "خیلی" to "kheyli", "کار" to "kaar", "کاری" to "kaari", "چیزی" to "chizi",
        "هیچ" to "hich", "دیگر" to "digar", "همه" to "hame", "فقط" to "faghat", "الو" to "aloo",
        "تلفن" to "telefon", "شماره" to "shomaare", "مکان" to "makaan", "صفحه" to "safhe",
        "پیامی" to "payaami", "نشد" to "nashod", "نمی‌توانم" to "nemitavaanam"
    )

    private val consonants: Map<Char, String> = mapOf(
        'ب' to "b", 'پ' to "p", 'ت' to "t", 'ث' to "s", 'ج' to "j", 'چ' to "ch", 'ح' to "h", 'خ' to "kh",
        'د' to "d", 'ذ' to "z", 'ر' to "r", 'ز' to "z", 'ژ' to "zh", 'س' to "s", 'ش' to "sh", 'ص' to "s",
        'ض' to "z", 'ط' to "t", 'ظ' to "z", 'غ' to "gh", 'ف' to "f", 'ق' to "gh", 'ک' to "k", 'ك' to "k",
        'گ' to "g", 'ل' to "l", 'م' to "m", 'ن' to "n", 'ه' to "h"
    )

    private val tens = mapOf(
        10 to "dah", 11 to "yaazdah", 12 to "davaazdah", 13 to "sizdah", 14 to "chahaardah", 15 to "paanzdah",
        16 to "shaanzdah", 17 to "hefdah", 18 to "hijdah", 19 to "noozdah", 20 to "bist", 30 to "si",
        40 to "chehel", 50 to "panjaah", 60 to "shast", 70 to "haftaad", 80 to "hashtaad", 90 to "navad"
    )
    private val ones = listOf("sefr", "yek", "do", "se", "chahaar", "panj", "shesh", "haft", "hasht", "noh")

    private fun isLetter(c: Char) = c in '\u0621'..'\u063F' || c in '\u0641'..'\u0652' || c in '\u067E'..'\u06D3'

    fun convert(text: String): String {
        val ascii = StringBuilder()
        for (c in text) {
            ascii.append(
                when (c) {
                    in '\u06F0'..'\u06F9' -> '0' + (c - '\u06F0')
                    in '\u0660'..'\u0669' -> '0' + (c - '\u0660')
                    '،' -> ','
                    '؟' -> '?'
                    '؛' -> ';'
                    else -> c
                }
            )
        }
        val out = StringBuilder()
        val word = StringBuilder()
        fun flush() {
            if (word.isNotEmpty()) {
                out.append(wordToLatin(word.toString()))
                word.setLength(0)
            }
        }
        for (c in ascii) {
            when {
                isLetter(c) -> word.append(c)
                c == '\u200c' || c.isWhitespace() -> { flush(); out.append(' ') }
                else -> { flush(); out.append(c) }
            }
        }
        flush()
        return Regex("\\d+").replace(out.toString()) { numberWords(it.value) }
    }

    private fun numberWords(d: String): String {
        val n = d.toIntOrNull() ?: return d
        if (d.length > 2) return d.map { ones[it - '0'] }.joinToString(" ")
        if (n < 10) return ones[n]
        tens[n]?.let { return it }
        return "${tens[n / 10 * 10]} o ${ones[n % 10]}"
    }

    private fun wordToLatin(w: String): String {
        dictionary[w]?.let { return it }
        if (w.length > 3 && w.endsWith("ها")) dictionary[w.dropLast(2)]?.let { return it + "haa" }
        return spell(w)
    }

    private fun spell(w: String): String {
        val toks = ArrayList<Pair<Boolean, String>>() // (is vowel, text)
        fun prevIsVowel() = toks.isNotEmpty() && toks.last().first
        for ((i, c) in w.withIndex()) {
            val next = w.getOrNull(i + 1)
            when (c) {
                'آ' -> toks.add(true to "aa")
                'ا' -> toks.add(true to if (i == 0) "a" else "aa")
                'و' -> when {
                    i > 0 && w[i - 1] == 'خ' && next == 'ا' -> {} // khaa- : the و is silent
                    i == 0 || prevIsVowel() -> toks.add(false to "v")
                    else -> toks.add(true to "u")
                }
                'ی', 'ي' -> when {
                    i == 0 || next == 'ا' || next == 'و' -> toks.add(false to "y")
                    else -> toks.add(true to "i")
                }
                'ه' -> if (i == w.length - 1 && toks.isNotEmpty() && !prevIsVowel()) toks.add(true to "e") else toks.add(false to "h")
                'ع', 'أ', 'إ' -> if (toks.isEmpty()) toks.add(true to "a")
                'ّ' -> if (toks.isNotEmpty() && !toks.last().first) toks.add(false to toks.last().second)
                'َ' -> toks.add(true to "a")
                'ِ' -> toks.add(true to "e")
                'ُ' -> toks.add(true to "o")
                else -> consonants[c]?.let { toks.add(false to it) }
            }
        }
        if (toks.isEmpty()) return ""
        val sb = StringBuilder()
        if (toks.none { it.first }) {
            // No vowel letters at all (e.g. کردن): give every other consonant a vowel -> kardan.
            for ((k, t) in toks.withIndex()) {
                sb.append(t.second)
                if (k % 2 == 0 && k != toks.size - 1) sb.append('a')
            }
            return sb.toString()
        }
        var k = 0
        while (k < toks.size) {
            if (toks[k].first) {
                sb.append(toks[k].second)
                k++
                continue
            }
            var e = k
            while (e < toks.size && !toks[e].first) e++
            val run = toks.subList(k, e).map { it.second }
            val atStart = k == 0
            // Break long consonant clusters into syllables: a vowel after the 1st consonant of an initial
            // cluster, then after every 2nd one (برگردان -> bergerdaan).
            var i = 0
            if (atStart && run.size >= 2) {
                sb.append(run[0]).append('e')
                i = 1
            }
            while (run.size - i >= 3) {
                sb.append(run[i]).append(run[i + 1]).append('e')
                i += 2
            }
            while (i < run.size) {
                sb.append(run[i])
                i++
            }
            k = e
        }
        return sb.toString()
    }
}
