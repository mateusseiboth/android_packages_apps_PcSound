package org.lineageos.pcsound.core

/** An app of one user: the same package in two users is two apps. */
data class AppRef(val userId: Int, val packageName: String)

/**
 * The output each app was sent to, for every user. Apps without an entry follow the system's output.
 *
 * Kept as one line per app, "userId<TAB>package<TAB>type,address"; a line that does not parse is dropped.
 */
data class AppOutputRules(val outputs: Map<AppRef, OutputKey> = emptyMap()) {

    fun isEmpty(): Boolean = outputs.isEmpty()

    fun forUser(userId: Int): Map<String, OutputKey> =
        outputs.filterKeys { it.userId == userId }.mapKeys { it.key.packageName }

    fun withOutput(app: AppRef, output: OutputKey?): AppOutputRules =
        AppOutputRules(output?.let { outputs + (app to it) } ?: (outputs - app))

    fun encode(): String =
        outputs.entries.joinToString(separator = "\n") { (app, key) ->
            "${app.userId}\t${app.packageName}\t${key.encode()}"
        }

    companion object {
        fun parse(text: String): AppOutputRules =
            AppOutputRules(text.lineSequence().mapNotNull(::parseLine).toMap())

        private fun parseLine(line: String): Pair<AppRef, OutputKey>? {
            val parts = line.split('\t')
            if (parts.size != 3 || parts[1].isEmpty()) return null
            val userId = parts[0].toIntOrNull() ?: return null
            val key = OutputKey.parse(parts[2]) ?: return null
            return AppRef(userId, parts[1]) to key
        }
    }
}
