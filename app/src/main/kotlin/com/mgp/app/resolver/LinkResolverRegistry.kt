package com.mgp.app.resolver

import com.mgp.app.domain.resolver.DownloadInput
import com.mgp.app.domain.resolver.LinkResolver
import com.mgp.app.domain.resolver.ResolverDescriptor
import java.util.Locale

/**
 * Thread-safe registry for built-in and future plugin-supplied [LinkResolver]s.
 *
 * Resolution order:
 * 1. If [DownloadInput.Url.sourcePluginId] is set and matches a registered resolver ID
 *    that accepts the input, that resolver runs first.
 * 2. Remaining matching resolvers ordered by [ResolverDescriptor.priority] descending
 *    (higher priority runs first; registration order breaks ties).
 */
class LinkResolverRegistry(
    initialResolvers: List<LinkResolver> = emptyList(),
) {
    private val lock = Any()
    private val resolvers = LinkedHashMap<String, LinkResolver>()

    init {
        initialResolvers.forEach(::register)
    }

    fun register(resolver: LinkResolver): LinkResolver? {
        val id = normalizeId(resolver.descriptor.id)
        require(id.isNotEmpty()) { "Resolver id must not be blank" }
        synchronized(lock) {
            return resolvers.put(id, resolver)
        }
    }

    fun unregister(resolverId: String): LinkResolver? {
        val id = normalizeId(resolverId)
        synchronized(lock) {
            return resolvers.remove(id)
        }
    }

    fun get(resolverId: String): LinkResolver? {
        val id = normalizeId(resolverId)
        if (id.isEmpty()) return null
        synchronized(lock) {
            return resolvers[id]
        }
    }

    fun allResolvers(): List<LinkResolver> = synchronized(lock) {
        resolvers.values.sortedByDescending { it.descriptor.priority }
    }

    fun allDescriptors(): List<ResolverDescriptor> =
        allResolvers().map { it.descriptor }

    fun matchingResolvers(input: DownloadInput): List<LinkResolver> {
        val preferredId = (input as? DownloadInput.Url)
            ?.sourcePluginId
            ?.let(::normalizeId)
            ?.takeIf { it.isNotEmpty() }

        val snapshot = synchronized(lock) {
            resolvers.entries.toList()
        }

        val prioritized = ArrayList<LinkResolver>()
        if (preferredId != null) {
            snapshot.firstOrNull { (id, _) -> id == preferredId }
                ?.value
                ?.takeIf { it.matches(input) }
                ?.let(prioritized::add)
        }

        snapshot
            .asSequence()
            .filter { (id, _) -> id != preferredId }
            .map { it.value }
            .sortedByDescending { it.descriptor.priority }
            .filter { it.matches(input) }
            .forEach(prioritized::add)

        return prioritized
    }

    fun canResolve(input: DownloadInput): Boolean =
        matchingResolvers(input).isNotEmpty()

    companion object {
        fun normalizeId(raw: String): String = raw.trim().lowercase(Locale.ROOT)
    }
}
