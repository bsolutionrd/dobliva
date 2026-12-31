plugins {
    id("com.android.application") version "8.13.0" apply false
    id("org.jetbrains.kotlin.android") version "2.2.20" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.20" apply false
}

// Diagnóstico temporal: expone la causa del fallo como anotación de Actions.
gradle.buildFinished {
    val f = failure
    if (f != null) {
        var c: Throwable? = f
        val parts = mutableListOf<String>()
        while (c != null && parts.size < 6) {
            parts += (c.javaClass.simpleName + ": " + (c.message ?: ""))
            c = c.cause
        }
        println("::error title=Dobliva build::" + parts.joinToString(" <- ").replace("\n", " | ").take(900))
    }
}
