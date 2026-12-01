package studio.kherry

import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import kotlin.math.sqrt

@Serializable
internal data class KnowledgeIndex(
    val providerId: Int,
    val endpoint: String,
    val model: String,
    val revisions: Map<String, Int>,
    val passages: List<IndexedPassage>,
)

@Serializable
internal data class IndexedPassage(
    val title: String,
    val contents: String,
    val embedding: List<Float>,
)

private val indexJson = Json { ignoreUnknownKeys = true }

internal fun LibraryItem.readKnowledgeIndex() = runCatching { indexJson.decodeFromString<KnowledgeIndex>(body) }.getOrNull()

internal fun LibraryItem.sourceRevision(): Int = 31 * title.hashCode() + body.hashCode()

internal suspend fun buildKnowledgeIndex(
    collection: String,
    sources: List<LibraryItem>,
    provider: ProviderProfile,
    model: String,
    key: String,
    requestMode: ModelRequestMode,
    progress: (Int, Int) -> Unit,
): LibraryItem {
    require(provider.protocol == ProviderProtocol.OPENAI) { "请选择支持 OpenAI Embeddings 的供应商。" }
    val passages = sources.flatMap { source ->
        source.body.chunked(1000).filter { it.isNotBlank() }.map { source.title to it }
    }
    require(passages.isNotEmpty()) { "所选知识集合没有文字资料。" }
    require(passages.size <= 512) { "集合超过 512 个段落，请拆分后再构建向量索引。" }
    val indexed = mutableListOf<IndexedPassage>()
    for (batch in passages.chunked(16)) {
        val vectors = fetchEmbeddings(provider, key, model, batch.map { it.second }, requestMode)
        val dimensions = indexed.firstOrNull()?.embedding?.size
        check(dimensions == null || vectors.first().size == dimensions) { "向量服务在构建期间改变了维数。" }
        indexed.addAll(batch.zip(vectors) { (title, contents), vector -> IndexedPassage(title, contents, vector) })
        progress(indexed.size, passages.size)
    }
    val index = KnowledgeIndex(provider.id, provider.endpoint, model, sources.associate { it.id to it.sourceRevision() }, indexed)
    return LibraryItem("knowledge-index:$collection", LibraryKind.VECTOR_INDEX, "向量索引", indexJson.encodeToString(index), collection)
}

internal suspend fun fetchEmbeddings(
    provider: ProviderProfile,
    apiKey: String,
    model: String,
    input: List<String>,
    requestMode: ModelRequestMode,
): List<List<Float>> {
    val url = requireNotNull(apiEndpoint(provider.endpoint)) { "向量服务地址无效。" }
    return requestMode.httpClient().preparePost(url.toString().trimEnd('/') + "/embeddings") {
        if (apiKey.isNotBlank()) bearerAuth(apiKey)
        contentType(ContentType.Application.Json)
        setBody(buildJsonObject {
            put("model", model)
            putJsonArray("input") { input.forEach { add(it) } }
        }.toString())
    }.execute { response ->
        val payload = parseObject(response.readLimitedBody(12_000_000).decodeToString())
        check(response.status.isSuccess()) { payload?.errorMessage() ?: "向量请求失败（HTTP ${response.status.value}）。" }
        val entries = (payload?.get("data") as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .mapNotNull { entry ->
                val position = (entry["index"] as? JsonPrimitive)?.intOrNull ?: return@mapNotNull null
                val vector = (entry["embedding"] as? JsonArray)?.map {
                    (it as? JsonPrimitive)?.floatOrNull?.takeIf(Float::isFinite)
                        ?: error("向量服务返回了无效的数值。")
                }.orEmpty()
                position to vector
            }.sortedBy { it.first }
        check(entries.map { it.first } == input.indices.toList()) { "向量服务返回的段落数量不符。" }
        val size = entries.firstOrNull()?.second?.size ?: 0
        check(size in 1..4096 && entries.all { it.second.size == size }) { "向量服务返回了无效的维数。" }
        entries.map { it.second }
    }
}

internal fun semanticPassages(query: List<Float>, passages: List<IndexedPassage>): String =
    passages.asSequence().mapNotNull { passage ->
        val score = similarity(query, passage.embedding) ?: return@mapNotNull null
        score to passage
    }.sortedByDescending { (score, _) -> score }.take(4)
        .joinToString("\n\n") { (_, passage) -> "资料：${passage.title}\n${passage.contents}" }

private fun similarity(first: List<Float>, second: List<Float>): Double? {
    if (first.size != second.size || first.isEmpty()) return null
    var dot = 0.0
    var leftNorm = 0.0
    var rightNorm = 0.0
    for (index in first.indices) {
        val left = first[index].toDouble()
        val right = second[index].toDouble()
        dot += left * right
        leftNorm += left * left
        rightNorm += right * right
    }
    val magnitude = sqrt(leftNorm * rightNorm)
    return (dot / magnitude).takeIf { it.isFinite() }
}

internal suspend fun retrieveKnowledge(
    query: String,
    collection: String,
    library: List<LibraryItem>,
    providers: List<ProviderProfile>,
    keys: Map<Int, String>,
    requestMode: ModelRequestMode,
): Pair<String, Boolean> {
    val sources = library.filter { it.kind == LibraryKind.SOURCE && (collection.isBlank() || it.collection == collection) }
    val fallback = { relevantPassages(query, sources) to false }
    val index = library.firstOrNull { it.kind == LibraryKind.VECTOR_INDEX && it.collection == collection }
        ?.readKnowledgeIndex() ?: return fallback()
    if (index.revisions != sources.associate { it.id to it.sourceRevision() }) return fallback()
    val provider = providers.firstOrNull {
        it.id == index.providerId && it.endpoint == index.endpoint && it.protocol == ProviderProtocol.OPENAI
    } ?: return fallback()
    return try {
        val queryVector = fetchEmbeddings(provider, keys[provider.id].orEmpty(), index.model, listOf(query), requestMode).single()
        val context = semanticPassages(queryVector, index.passages)
        if (context.isBlank()) fallback() else context to true
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        fallback()
    }
}
