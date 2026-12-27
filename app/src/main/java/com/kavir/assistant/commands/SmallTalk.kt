package com.kavir.assistant.commands

/**
 * Everyday chat without any server: a set of hand-written lines per topic, never the same line
 * twice in a row. It recognises phrases; it does not understand language like a chat model.
 */
object SmallTalk {
    /** [followUp] handles the answer to a question; it returns null when the answer is not chat. */
    class Reply(val text: String, val followUp: ((String) -> Reply?)? = null)

    private val used = HashMap<String, MutableList<Int>>()

    @Synchronized
    private fun pick(topic: String, lines: List<String>): String {
        val seen = used.getOrPut(topic) { mutableListOf() }
        if (seen.size >= lines.size) {
            val last = seen.last()
            seen.clear()
            if (lines.size > 1) seen.add(last)
        }
        val i = lines.indices.filter { it !in seen }.random()
        seen.add(i)
        return lines[i]
    }

    private fun has(t: String, vararg keys: String) = keys.any { " $t ".contains(" $it ") }

    private val jokes = listOf(
        "به ساعت گفتم چرا عقبی؟ گفت دارم خاطرات مرور می‌کنم.",
        "رفتم باشگاه ثبت‌نام کنم، پله داشت. گفتم برای روز اول کافیه.",
        "گوشیم گفت حافظه‌ام پره. گفتم خوش به حالت، مال من که خالیه.",
        "به یخچال گفتم چیزی داری؟ گفت آره، یه نور خیلی قشنگ.",
        "می‌خواستم زود بخوابم، ولی گوشی گفت فقط یه ویدیوی دیگه. اون یه ویدیو الان سه ساله شده.",
        "معلم گفت با «امیدوارم» جمله بساز. گفتم امیدوارم سؤال بعدی رو از من نپرسی."
    )
    private val jokesEn = listOf(
        "I told my phone it needed a break. It said it was already on two percent.",
        "I wanted to tell you a UDP joke, but you might not get it.",
        "My fridge and I are close. I visit it every ten minutes for no reason."
    )
    private val stories = listOf(
        "یه شب یه چراغ خیابون تصمیم گرفت مرخصی بگیره. همه‌جا تاریک شد و مردم تازه ستاره‌ها رو دیدن. از اون شب، چراغ هر ماه یه شب مرخصی داره و هیچ‌کس شکایتی نمی‌کنه.",
        "پیرمردی هر روز برای یه گلدون خالی آب می‌ریخت. همسایه‌ها می‌خندیدن. بهار که شد یه جوونه دراومد. گفت: من نمی‌دونستم توش دونه هست، فقط نمی‌خواستم اگه بود، تشنه بمونه."
    )

    fun reply(t: String, fa: Boolean): Reply? {
        if (!fa) return english(t)
        if (has(t, "جوک", "جک", "لطیفه", "بخندونم", "بخندون")) {
            return Reply(pick("joke", jokes) + " " + pick("joke-after", listOf("یکی دیگه بگم؟", "بازم بگم؟", "این چطور بود؟ یکی دیگه؟")), another(true))
        }
        if (has(t, "داستان", "قصه")) return Reply(pick("story", stories))
        if (has(t, "حوصلم سر رفته", "حوصله ام سر رفته", "حوصلم سررفته", "بیکارم")) {
            return Reply(
                pick("bored", listOf("بیا حوصله‌ت رو سر جاش بیاریم! جوک بگم یا داستان؟", "ای بابا. جوک می‌خوای یا یه داستان کوتاه؟", "من که همیشه وقت دارم. جوک یا داستان؟")),
                another(false)
            )
        }
        if (has(t, "خستم", "خسته ام", "خسته شدم")) {
            return Reply(pick("tired", listOf("خسته نباشی. امروز روز سنگینی بود؟", "پس یه کم آروم‌تر پیش می‌ریم. چی خسته‌ت کرده؟", "حق داری. یه نفس بکش. کار زیاد بوده یا خواب کم؟")), listen())
        }
        if (has(t, "ناراحتم", "دلم گرفته", "حالم خوب نیست", "حالم بده", "غمگینم")) {
            return Reply(pick("sad", listOf("متأسفم که حالت خوب نیست. دوست داری بگی چی شده؟", "من گوش می‌دم. چی پیش اومده؟")), listen())
        }
        if (has(t, "خوشحالم", "حالم عالیه", "خیلی خوبم")) {
            return Reply(pick("happy", listOf("چه خوب! چی خوشحالت کرده؟", "ای جان! تعریف کن ببینم.")), listen())
        }
        if (has(t, "چطوری", "حالت چطوره", "خوبی", "چه خبر", "چخبر")) {
            return Reply(pick("how", listOf("خوبم، مرسی. تو چطوری؟", "عالی‌ام. امروزت چطور بود؟", "سلامتی! تو چه خبر؟")), listen())
        }
        if (has(t, "اسمت چیه", "کی هستی", "تو کی هستی")) return Reply("من کویرم، دستیار گوشیت. کارهای گوشی رو انجام می‌دم و گاهی هم مزه می‌پرونم.")
        if (has(t, "دوستت دارم", "عاشقتم")) return Reply(pick("love", listOf("لطف داری! منم از حرف زدن باهات خوشم میاد.", "ای بابا، خجالتم دادی.")))
        if (has(t, "ممنون", "مرسی", "دمت گرم", "متشکرم")) return Reply(pick("thanks", listOf("خواهش می‌کنم.", "قربانت.", "کاری نکردم.", "نوش جان!")))
        if (has(t, "سلام", "درود")) return Reply(pick("hi", listOf("سلام! جانم؟", "سلام سلام. در خدمتم.", "درود! چی کار کنیم؟", "سلام، خوش اومدی.")))
        return null
    }

    private fun english(t: String): Reply? = when {
        has(t, "joke") -> Reply(pick("joke-en", jokesEn))
        has(t, "i am bored", "i m bored") -> Reply("Let's fix that. Ask me for a joke.")
        has(t, "how are you") -> Reply(pick("how-en", listOf("Doing great. How about you?", "All good. How was your day?")), listen(false))
        has(t, "thank you", "thanks") -> Reply(pick("thanks-en", listOf("You're welcome.", "Any time.", "My pleasure.")))
        has(t, "hello", "hi", "hey") -> Reply(pick("hi-en", listOf("Hello! What can I do?", "Hi there.", "Hey, I'm listening.")))
        else -> null
    }

    /** After "another one?" or "joke or story?". */
    private fun another(yesMeansJoke: Boolean): (String) -> Reply? = { a ->
        when {
            has(a, "داستان", "قصه") -> reply("داستان", true)
            has(a, "جوک", "جک") -> reply("جوک", true)
            yesMeansJoke && Choice.isYes(a) -> reply("جوک", true)
            Choice.isNo(a) -> Reply("باشه. هر وقت خواستی بگو.")
            else -> null
        }
    }

    /** After a question about how the user is: acknowledge short answers, leave commands alone. */
    private fun listen(fa: Boolean = true): (String) -> Reply? = { a ->
        when {
            !fa -> if (has(a, "good", "fine", "great")) Reply("Glad to hear it.") else null
            has(a, "خوبم", "عالی", "خوب بود", "بد نیست", "بد نبود") -> Reply(pick("good", listOf("خدا رو شکر. امیدوارم همین‌طور بمونه.", "چه خوب. کاری هست انجام بدم؟")))
            has(a, "خسته", "بد بود", "سخت بود", "کار زیاد", "درس", "امتحان", "خواب") ->
                Reply(pick("hard", listOf("روز سختی داشتی پس. اگه خواستی یه جوک بگم حال‌وهوات عوض شه.", "می‌فهمم. یه کم استراحت حقته.")))
            else -> null
        }
    }
}
