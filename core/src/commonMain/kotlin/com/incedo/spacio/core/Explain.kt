package com.incedo.spacio.core

/** Legt in gewone taal uit wat een bekende map is. Null als de app het niet weet. */
object Explain {
    private val byName = mapOf(
        "node_modules" to msg("folder.node_modules"),
        ".git" to msg("folder.git"),
        ".venv" to msg("folder.venv"),
        "venv" to msg("folder.venv"),
        "target" to msg("folder.target"),
        "build" to msg("folder.build"),
        "dist" to msg("folder.dist"),
        "Pods" to msg("folder.pods"),
        "DerivedData" to msg("folder.deriveddata"),
        ".next" to msg("folder.next"),
        ".gradle" to msg("folder.gradle"),
        ".DS_Store" to msg("folder.ds_store"),
    )
    private val inHome = mapOf(
        "Library" to msg("folder.library"),
        "Library/Caches" to msg("folder.library_caches"),
        "Library/Application Support" to msg("folder.library_application_support"),
        "Library/Containers" to msg("folder.library_containers"),
        "Library/Group Containers" to msg("folder.library_group_containers"),
        "Library/Developer" to msg("folder.library_developer"),
        "Library/Mobile Documents" to msg("folder.library_mobile_documents"),
        "Library/CloudStorage" to msg("folder.library_cloudstorage"),
        "Library/Android" to msg("folder.library_android"),
        "Library/Messages" to msg("folder.library_messages"),
        "Library/Mail" to msg("folder.library_mail"),
        "Library/Photos" to msg("folder.library_photos"),
        "Downloads" to msg("folder.downloads"),
        ".cache" to msg("folder.cache"),
        ".ollama" to msg("folder.ollama"),
        ".lmstudio" to msg("folder.lmstudio"),
        ".claude" to msg("folder.claude"),
        ".codex" to msg("folder.codex"),
        ".cursor" to msg("folder.cursor"),
        ".vscode" to msg("folder.vscode"),
        ".npm" to msg("folder.npm"),
        ".cargo" to msg("folder.cargo"),
        ".rustup" to msg("folder.rustup"),
        ".nvm" to msg("folder.nvm"),
        ".m2" to msg("folder.m2"),
        ".docker" to msg("folder.docker"),
        ".ssh" to msg("folder.ssh"),
        ".Trash" to msg("folder.trash"),
    )

    fun of(path: String, home: String): Message? =
        (if (isWithin(path, home)) inHome[path.removePrefix(home).trim('/')] else null)
            ?: byName[
                path.substringAfterLast(
                    '/',
                ),
            ]
}
