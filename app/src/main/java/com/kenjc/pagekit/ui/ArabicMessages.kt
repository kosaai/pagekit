package com.kenjc.pagekit.ui

/** Translate known application errors without altering the underlying protocol. */
internal fun arabicErrorMessage(message: String): String = when {
    message.startsWith("Navigation timed out", ignoreCase = true) -> "انتهت مهلة التنقل"
    message.startsWith("Navigation was superseded") -> "أُلغي التنقل بسبب بدء تنقل جديد"
    message.startsWith("JavaScript response timed out") -> "انتهت مهلة استجابة JavaScript؛ ربما نُفذت العملية بالفعل."
    message.startsWith("invalid LLM endpoint") -> "عنوان LLM غير صالح"
    message.startsWith("LLM endpoint must be an absolute URL") -> "يجب أن يكون عنوان LLM رابطًا كاملًا دون بيانات اعتماد أو استعلام أو جزء مرجعي"
    message.startsWith("LLM endpoint must use HTTPS") -> "يجب استخدام HTTPS لعنوان LLM؛ يُسمح بـ HTTP محليًا فقط"
    message.startsWith("LLM model is not configured") -> "لم يُحدّد نموذج LLM"
    message.startsWith("failed to persist LLM settings") -> "تعذّر حفظ إعدادات LLM"
    message.startsWith("net::ERR_") -> "خطأ في اتصال الشبكة ($message)"
    message == "Failed requirement." -> "الإعدادات غير صالحة"
    else -> message
}
