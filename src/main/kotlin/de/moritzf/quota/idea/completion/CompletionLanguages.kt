package de.moritzf.quota.idea.completion

import de.moritzf.quota.idea.settings.InlinePreferences

/** Registration alone must never opt a new language or a plain-text fallback into completion. */
internal class CompletionLanguages(preferences: InlinePreferences) {
    private val allOthers = preferences.allOtherLanguages
    private val disabled =
        preferences.disabledLanguages.split(',').filter(String::isNotBlank).toSet()

    fun accepts(id: String, extension: String?): Boolean =
        id !in disabled && (allOthers || extension?.lowercase() in defaultExtensions(id))

    companion object {
        // JetBrains AI Assistant's "Languages and corresponding file types". Match both the
        // IntelliJ language ID and the extension: e.g. Python .pyw and TEXT .log are All others.
        private val defaults =
            mapOf(
                    "JAVA" to "java",
                    "kotlin" to "kt kts",
                    "Python" to "py ipynb",
                    "Jupyter" to "ipynb",
                    "Rust" to "rs rsx",
                    "go" to "go",
                    "ObjectiveC" to "c h cpp cc cp hpp h++",
                    "C#" to "cs",
                    "ruby" to "rb ruby rbw ru",
                    "RBS" to "rbs",
                    "RHTML" to "erb rhtml",
                    "PHP" to "php phtml phpt ctp",
                    "Scala" to "scala sbt",
                    "Scala 3" to "scala",
                    "sbt" to "sbt",
                    "HCL" to "tf hcl",
                    "HCL-Terraform" to "tf",
                    "XML" to "xml",
                    "JSON" to "json",
                    "yaml" to "yaml yml",
                    "Properties" to "properties",
                    "Markdown" to "md markdown mkd mkdn rmd",
                    "TEXT" to "txt",
                    "HTML" to "html htm xhtml xht",
                    "XHTML" to "xhtml xht",
                    "CSS" to "css",
                    "SCSS" to "scss",
                    "SASS" to "sass",
                    "LESS" to "less",
                    "JavaScript" to "js jsx es6 sjs jsm pac",
                    "ECMAScript 6" to "js jsx es6 sjs jsm pac",
                    "JSX Harmony" to "jsx js",
                    "TypeScript" to "ts tsx",
                    "TypeScript JSX" to "tsx",
                    "Vue" to "vue",
                    "SQL" to "sql ddl db2 udf",
                    "GenericSQL" to "sql ddl db2 udf",
                )
                .mapValues { (_, extensions) -> extensions.split(' ').toSet() }

        fun defaultExtensions(id: String): Set<String> = defaults[id].orEmpty()
    }
}
