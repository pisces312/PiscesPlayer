package com.pisces312.piscesplayer.data.analysis

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal fun analysisSourceStamp(uri: String, size: Long, modified: Long): String =
    JSONArray(listOf(uri, size, modified)).toString()

internal data class AnalysisVersion<T>(val id: String, val name: String, val createdAt: Long, val result: T)

internal data class AnalysisVersions<T>(
    val activeId: String? = null,
    val entries: List<AnalysisVersion<T>> = emptyList(),
) {
    init {
        require((activeId == null && entries.isEmpty()) || entries.any { it.id == activeId })
        require(entries.distinctBy { it.id }.size == entries.size)
    }

    val active get() = entries.firstOrNull { it.id == activeId }

    fun add(result: T, name: String = ""): AnalysisVersions<T> {
        val version = AnalysisVersion(UUID.randomUUID().toString(), name, System.currentTimeMillis(), result)
        return AnalysisVersions(version.id, listOf(version) + entries)
    }

    fun select(id: String): AnalysisVersions<T> = copy(activeId = id)

    fun rename(id: String, name: String): AnalysisVersions<T> =
        copy(entries = entries.map { if (it.id == id) it.copy(name = name) else it })

    fun update(id: String, result: T): AnalysisVersions<T> =
        copy(entries = entries.map { if (it.id == id) it.copy(result = result) else it })

    fun delete(id: String): AnalysisVersions<T> {
        val remaining = entries.filterNot { it.id == id }
        return AnalysisVersions(if (activeId == id) remaining.firstOrNull()?.id else activeId, remaining)
    }
}

// Repositories serialize changes to a song's catalog, including the empty catalog after deleting its last version.
internal class AnalysisVersionStore<T>(
    private val root: File,
    private val encode: (T) -> JSONObject,
    private val decode: (JSONObject) -> T,
) {
    fun load(fileName: String, source: String): AnalysisVersions<T>? {
        val file = File(root, fileName)
        if (!file.exists()) return null
        val data = JSONObject(file.readText())
        if (data.getString("source") != source) return null
        return decodeCatalog(data, decode)
    }

    companion object {
        fun <T> decodeCatalog(data: JSONObject, decode: (JSONObject) -> T): AnalysisVersions<T> {
            require(data.getInt("schema") == 1)
            val versions = data.getJSONArray("versions")
            return AnalysisVersions(data.optString("active").ifEmpty { null }, List(versions.length()) { index ->
                val entry = versions.getJSONObject(index)
                AnalysisVersion(entry.getString("id"), entry.getString("name"), entry.getLong("createdAt"),
                    decode(entry.getJSONObject("result")))
            })
        }
    }

    fun save(fileName: String, source: String, versions: AnalysisVersions<T>) {
        val data = JSONObject()
            .put("schema", 1)
            .put("source", source)
            .put("active", versions.activeId.orEmpty())
            .put("versions", JSONArray(versions.entries.map {
                JSONObject().put("id", it.id).put("name", it.name).put("createdAt", it.createdAt)
                    .put("result", encode(it.result))
            }))
        check(root.isDirectory || root.mkdirs() || root.isDirectory)
        val staging = Files.createTempFile(root.toPath(), "versions-", ".tmp")
        try {
            staging.toFile().writeText(data.toString())
            Files.move(staging, File(root, fileName).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            Files.deleteIfExists(staging)
        }
    }
}
