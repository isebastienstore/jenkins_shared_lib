package sn.ct2s.jenkins.lims

/** Validation shared by the LIMS steps; existing pipeline steps are unaffected. */
class PipelineArguments implements Serializable {
    static String required(Map options, String name) {
        String value = options[name]?.toString()?.trim()
        if (!value || value.contains('\n') || value.contains('\r')) {
            throw new IllegalArgumentException("Le paramètre ${name} est obligatoire et doit tenir sur une ligne.")
        }
        value
    }

    static boolean flag(Map options, String name, boolean defaultValue) {
        if (!options.containsKey(name)) {
            return defaultValue
        }
        if (!(options[name] instanceof Boolean)) {
            throw new IllegalArgumentException("Le paramètre ${name} doit être un booléen.")
        }
        options[name]
    }

    static String imageUri(Map options) {
        String value = required(options, 'imageUri')
        if (!(value ==~ /[a-z0-9][a-z0-9.\-:]*(\/[a-z0-9][a-z0-9._\/-]*)+/)) {
            throw new IllegalArgumentException('imageUri doit désigner un dépôt Docker sans tag ni digest.')
        }
        value
    }

    static List<String> tags(Map options) {
        if (!(options.tags instanceof List) || options.tags.isEmpty()) {
            throw new IllegalArgumentException('tags doit contenir au moins un tag Docker explicite.')
        }
        options.tags.collect { tag ->
            String value = tag?.toString()
            if (!value || !(value ==~ /[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}/)) {
                throw new IllegalArgumentException('Un tag Docker est invalide.')
            }
            value
        }.unique()
    }

    static String relativeDirectory(Map options, String name, String defaultValue) {
        String value = options.containsKey(name) ? required(options, name) : defaultValue
        if (!(value ==~ /[A-Za-z0-9_.\/-]+/) || value.startsWith('/') ||
            value.tokenize('/').any { it == '..' }) {
            throw new IllegalArgumentException("${name} doit rester dans le workspace.")
        }
        value
    }

    static String imageReference(Map options, String name) {
        String value = required(options, name)
        if (!(value ==~ /[A-Za-z0-9][A-Za-z0-9._\/:@-]*/) ||
            !(value.contains('@sha256:') || value.tokenize('/').last().contains(':')) ||
            value.endsWith(':latest')) {
            throw new IllegalArgumentException("${name} doit contenir un tag versionné ou un digest, différent de latest.")
        }
        value
    }
}
