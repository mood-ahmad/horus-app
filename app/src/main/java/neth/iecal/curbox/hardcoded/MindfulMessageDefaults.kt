package neth.iecal.curbox.hardcoded

import android.content.Context
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_DE
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_ES
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_IT
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_JA
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_PT
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_RU
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_TR
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_ZH
import neth.iecal.curbox.hardcoded.mindful.MINDFUL_MESSAGES_VI
import java.util.Locale

/**
 * The built in Mindful Messages. They are shipped with the app, never typed by the user, and one
 * is picked at random each time a message is due. Every message uses only tokens the overlay can
 * resolve, so nothing is ever shown raw.
 *
 * Tone: gentle on the surface, quietly unsettling underneath, so the reader has to think about
 * what they are doing. Nothing threatening, nothing about self harm.
 *
 * The Arabic set is written by hand. The remaining languages still fall back to English until
 * their own set is written; see [messagesFor].
 */
object MindfulMessageDefaults {

    /** Gap before the first message, counted from the moment a supported app is opened. */
    const val FIRST_MESSAGE_DELAY_MS = 5 * 60 * 1000L

    /** The gap shrinks to this and then grows back to [LONGEST_GAP_MS]. */
    const val SHORTEST_GAP_MS = 30 * 1000L
    const val LONGEST_GAP_MS = FIRST_MESSAGE_DELAY_MS

    /** How much each gap changes, so the curve walks between the two ends instead of jumping. */
    const val GAP_STEP_MS = 30 * 1000L

    fun messagesFor(languageTag: String): List<String> =
        when (languageTag.lowercase(Locale.ROOT).substringBefore('-')) {
            "ar" -> ARABIC
            "de" -> MINDFUL_MESSAGES_DE
            "es" -> MINDFUL_MESSAGES_ES
            "it" -> MINDFUL_MESSAGES_IT
            "ja" -> MINDFUL_MESSAGES_JA
            "pt" -> MINDFUL_MESSAGES_PT
            "ru" -> MINDFUL_MESSAGES_RU
            "tr" -> MINDFUL_MESSAGES_TR
            "zh" -> MINDFUL_MESSAGES_ZH
            "vi" -> MINDFUL_MESSAGES_VI
            else -> ENGLISH
        }

    /**
     * Every app Horus ships a detector for that is actually installed here. Mindful Messages targets
     * these by default, so the feature works without the user picking anything first.
     */
    fun installedSupportedApps(context: Context): List<String> {
        val installed = context.packageManager.getInstalledPackages(0).map { it.packageName }.toSet()
        return ReelAppConfig.reelData.keys.filter { it in installed }
    }

        private val ENGLISH: List<String> = listOf(
            "Nothing here is new since the last time you looked.",
            "You opened {app_name} {app_opens_today} times today. Each time felt necessary.",
            "The scroll is not going anywhere. It never was.",
            "You have been here for {live_session_duration}. The feed has not noticed.",
            "Your screen time today is {screentime_today}. That number was made of moments like this one.",
            "Nothing you are about to see was chosen for you. It was chosen for everyone.",
            "Put it down and the room comes back.",
            "You are not waiting for anything here. You are just staying.",
            "Ten seconds ago you decided to stop. This is the same decision.",
            "Your hand moved before you did.",
            "Ask yourself what you came here to find.",
            "The app does not miss you when you leave. It is not built to.",
            "Somewhere behind this screen is a day you meant to have.",
            "You are reading this because you opened {app_name} again.",
            "There is nothing at the bottom of this. You know that already.",
            "Time spent here is not lost. It is spent, knowingly.",
            "{app_name} is not where your day is happening.",
            "You are here for the feeling of being somewhere else.",
            "This is not rest. Rest does not need a screen.",
            "Whatever you are avoiding is still there, and it is smaller than this.",
            "You keep the app open the way people keep a light on.",
            "The feed will still be here tonight. Tonight will not.",
            "You were doing something before this.",
            "You have used {mindful_apps_usage_today} in these apps today.",
            "The quiet is on the other side of this screen.",
            "Look up. The ceiling has been waiting the whole time.",
            "Nothing in here asks anything of you. That is the problem.",
            "You are not bored. You are avoiding.",
            "This is the third time this hour. The hour noticed.",
            "Your attention is not a resource for this app to spend.",
            "{app_name} does not know your name. It knows your habits.",
            "You did not choose to be here just now. Something brought you.",
            "Each swipe is a small yes you did not mean to give.",
            "The room is quiet. You are the one making noise.",
            "Your eyes are tired in a way sleep will not fix.",
            "You are looking for something you already had before you opened this.",
            "Five minutes here is five minutes. Nothing makes it smaller.",
            "You will not remember this scroll tomorrow. You remember what you skipped.",
            "The screen is warm. The day outside is not.",
            "You are here because stopping felt harder than continuing.",
            "Count how many times today you meant to stop.",
            "{app_name} is designed to be hard to leave. That is not your failing.",
            "You can leave. That is still true.",
            "You are the one holding the phone.",
            "Nothing here is urgent. Nothing here ever is.",
            "Your time today: {app_usage_today} in this app alone.",
            "You are keeping yourself company with something that does not know you.",
            "This is what a habit looks like from the inside.",
            "You did not plan this moment. It happened to you.",
            "There is a version of tonight where you never opened this.",
            "Your thumb knows the way. You do not have to follow it.",
            "Look at how much of today went here: {screentime_today}.",
            "You are here again, and nothing has changed, and nothing will.",
            "The feeling you want is not in this feed.",
            "Put the phone down for one minute and see what remains.",
            "You are not resting. You are waiting.",
            "Every reel counted today: {reel_count}. Each one felt short.",
            "Nothing you do here will be remembered by anyone, including you.",
            "You are borrowing time from tomorrow.",
            "The app is not tired. You are.",
            "You stopped reading a while ago. This is the same screen.",
            "Something in you already wanted to close this.",
            "You are searching for a reason to stay awake.",
            "Whatever this is filling, it will need filling again in an hour.",
            "The world is happening somewhere else, at normal speed.",
            "You do not have to finish this.",
            "{app_name} does not need you. It needs your minutes.",
            "You are allowed to be bored.",
            "Nothing here will be enough. That is how it is built.",
            "You have been holding your breath a little. Let it out.",
            "This is not connection. It is only the shape of it.",
            "You came here to feel something. You feel the same.",
            "The screen does not love you back.",
            "You are waiting for the feed to end. It does not end.",
            "Your day is being spent in small pieces you will not miss.",
            "One minute from now, you will still be here unless you decide otherwise.",
            "You are not lost. You know exactly where you are.",
            "Ask what you would be doing if this app did not exist.",
            "Yesterday you used these apps for {mindful_apps_usage_today} too.",
            "You are here out of habit, not want.",
            "The silence after you close this is not empty.",
            "Nothing on this screen is more important than what you left.",
            "You have seen this already. You will see it again.",
            "This is the pause you keep not taking.",
            "Your attention is worth more than this hour.",
            "You are not the only one doing this right now. That does not make it better.",
            "Put it down while it is still your choice.",
            "You keep coming back to a place that gives you nothing to keep.",
            "Whatever you are feeling, this will not change it.",
            "You have spent {live_session_duration} here this time.",
            "There is nothing to catch up on.",
            "You are holding a small light and calling it a day.",
            "Look at the time. It kept going.",
            "You did not need this. You wanted the noise.",
            "Leaving now costs nothing.",
            "You are one decision away from the rest of your evening.",
            "The feed is not a place. You cannot be in it.",
            "You are doing this instead of something you would rather remember.",
            "Close it. The next five minutes are still yours.",
            "Nothing in this app will ever tell you it is enough."
        )

        private val ARABIC: List<String> = listOf(
            "مفيش حاجة جديدة هنا من آخر مرة بصّيت.",
            "فتحت {app_name} {app_opens_today} مرة النهاردة. كل مرة حسّيت إنها ضرورية.",
            "السكرول ده مش رايح مكان. عمره ما كان رايح.",
            "إنت قاعد هنا من {live_session_duration}. الفيد ما لاحظش.",
            "وقت الشاشة النهاردة {screentime_today}. الرقم ده اتعمل من لحظات زي دي.",
            "اللي هتشوفه دلوقتي مش متختار ليك. متختار للكل.",
            "سيبه، والأوضة هترجع تاني.",
            "إنت مش مستني حاجة هنا. إنت بس قاعد.",
            "من عشر ثواني قررت تقف. ده نفس القرار.",
            "إيدك اتحركت قبلك.",
            "اسأل نفسك جيت هنا تدوّر على إيه.",
            "التطبيق مش بيوحشه غيابك. مش متعمول كده.",
            "ورا الشاشة دي فيه يوم كنت ناوي تعيشه.",
            "إنت بتقرا ده لأنك فتحت {app_name} تاني.",
            "مفيش حاجة في آخر الفيد. إنت عارف كده خلاص.",
            "الوقت اللي بيعدي هنا مش ضايع. إنت بتصرفه وإنت عارف.",
            "{app_name} مش مكان يومك.",
            "إنت هنا عشان إحساس إنك في حتة تانية.",
            "ده مش راحة. الراحة مش محتاجة شاشة.",
            "اللي بتهرب منه لسه موجود، وأصغر من ده بكتير.",
            "إنت سايب التطبيق مفتوح زي ما حد بيسيب نور مولّع.",
            "الفيد هيكون موجود بالليل. الليل مش هيكون.",
            "كنت بتعمل حاجة قبل كده.",
            "استخدمت {mindful_apps_usage_today} في التطبيقات دي النهاردة.",
            "الهدوء في الناحية التانية من الشاشة.",
            "بصّ فوق. السقف مستنيك من الأول.",
            "مفيش حاجة هنا بتطلب منك حاجة. دي المشكلة.",
            "إنت مش زهقان. إنت بتهرب.",
            "دي تالت مرة في الساعة دي. الساعة خدت بالها.",
            "انتباهك مش مورد يصرفه التطبيق ده.",
            "{app_name} مش عارف اسمك. عارف عاداتك.",
            "إنت ما اخترتش تكون هنا دلوقتي. حاجة جابتك.",
            "كل سحبة موافقة صغيرة إنت ما قصدتهاش.",
            "الأوضة هادية. إنت اللي بتعمل الصوت.",
            "عينك تعبانة بطريقة النوم مش هيصلحها.",
            "إنت بتدوّر على حاجة كانت معاك قبل ما تفتح ده.",
            "خمس دقايق هنا خمس دقايق. مفيش حاجة بتصغّرها.",
            "مش هتفتكر السكرول ده بكرة. هتفتكر اللي سيبته.",
            "الشاشة دافية. النهار برة مش دافي.",
            "إنت هنا لأن التوقف كان أصعب من التكملة.",
            "عدّ كام مرة النهاردة قلت هقف.",
            "{app_name} متصمم إنه يكون صعب تسيبه. ده مش فشلك.",
            "تقدر تمشي. ده لسه صح.",
            "إنت اللي ماسك الموبايل.",
            "مفيش حاجة هنا مستعجلة. عمرها ما كانت.",
            "وقتك النهاردة: {app_usage_today} في التطبيق ده لوحده.",
            "إنت بتسلّي نفسك بحاجة مش عارفاك.",
            "دي شكل العادة من جوه.",
            "إنت ما خططتش للحظة دي. هي حصلتلك.",
            "فيه نسخة من الليلة دي إنت ما فتحتش فيها ده.",
            "إصبعك عارف الطريق. مش لازم تمشي وراه.",
            "بصّ قد إيه من النهاردة راح هنا: {screentime_today}.",
            "إنت هنا تاني، ومفيش حاجة اتغيرت، ومش هتتغير.",
            "الإحساس اللي بتدور عليه مش في الفيد ده.",
            "سيّب الموبايل دقيقة وشوف إيه اللي فاضل.",
            "إنت مش بترتاح. إنت مستني.",
            "عدد الريلز النهاردة: {reel_count}. كل واحد فيهم حسّيته قصير.",
            "مفيش حاجة بتعملها هنا حد هيفتكرها، حتى إنت.",
            "إنت بتستلف وقت من بكرة.",
            "التطبيق مش تعبان. إنت اللي تعبان.",
            "إنت بطلت تقرا من شوية. دي نفس الشاشة.",
            "فيه حاجة جواك كانت عايزة تقفل ده من بدري.",
            "إنت بتدوّر على سبب يخلّيك تسهر.",
            "أي حاجة بتملاها دلوقتي هتحتاج تتفضى تاني بعد ساعة.",
            "الدنيا بتحصل في حتة تانية، بسرعة طبيعية.",
            "مش لازم تخلّص ده.",
            "{app_name} مش محتاجك. محتاج دقايقك.",
            "مسموح لك تزهق.",
            "مفيش حاجة هنا هتكفي. ده اللي اتبنى عليه.",
            "إنت حابس نفسك شوية. طلّعه.",
            "ده مش تواصل. ده شكله بس.",
            "جيت هنا تحسّ بحاجة. حاسس بنفس الحاجة.",
            "الشاشة مش بتحبك بالمقابل.",
            "إنت مستني الفيد يخلص. هو مش بيخلص.",
            "يومك بيتصرف في حتت صغيرة مش هتفتقدها.",
            "بعد دقيقة من دلوقتي، هتكون لسه هنا إلا لو قررت غير كده.",
            "إنت مش تايه. إنت عارف إنت فين بالظبط.",
            "اسأل نفسك كنت هتعمل إيه لو التطبيق ده مش موجود.",
            "امبارح وقت شاشتك كان {screentime_yesterday} برضه.",
            "إنت هنا من العادة، مش من الرغبة.",
            "السكون بعد ما تقفل ده مش فاضي.",
            "مفيش حاجة على الشاشة دي أهم من اللي سيبته.",
            "إنت شفت ده خلاص. هتشوفه تاني.",
            "دي الوقفة اللي مش بتاخدها.",
            "انتباهك أغلى من الساعة دي.",
            "إنت مش لوحدك اللي بيعمل كده دلوقتي. ده مش بيخليه أحسن.",
            "سيبه وإنت لسه صاحب القرار.",
            "إنت بترجع لمكان مبيخليكش حاجة تتمسك بيها.",
            "أي حاجة حاسس بيها، ده مش هيغيرها.",
            "قعدت هنا {live_session_duration} المرة دي.",
            "مفيش حاجة محتاجة تتلحق.",
            "إنت ماسك نور صغير وبتسميه يوم.",
            "بصّ في الساعة. هي كمّلت.",
            "إنت مش محتاج ده. إنت عايز الدوشة.",
            "الخروج من هنا مكلّفش حاجة.",
            "إنت على قرار واحد من باقي ليلتك.",
            "الفيد مش مكان. مش ممكن تكون جواه.",
            "إنت بتعمل ده بدل حاجة نفسك تفتكرها.",
            "اقفله. الخمس دقايق الجاية لسه بتوعك.",
            "مفيش حاجة في التطبيق ده هتقولك إنه كفاية."
        )
}
