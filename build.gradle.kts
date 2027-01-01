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

// Diagnóstico: captura errores del compilador Kotlin como anotación.
val kotlinErrors = mutableListOf<String>()
allprojects {
    tasks.configureEach {
        doFirst {
            logging.addStandardOutputListener { m: CharSequence ->
                if (m.contains("e: ") || m.contains("error:")) kotlinErrors.add(m.toString())
            }
            logging.addStandardErrorListener { m: CharSequence ->
                if (m.contains("e: ") || m.contains("error:")) kotlinErrors.add(m.toString())
            }
        }
    }
}
gradle.buildFinished {
    if (kotlinErrors.isNotEmpty()) {
        println("::error title=Kotlin::" + kotlinErrors.joinToString(" | ").replace("\n", " ").take(1500))
    }
}
