package com.airyl77.planetarium

import java.text.Normalizer

/** @property detail what kind of object it is, shown under the name. */
class SearchResult(val name: String, val detail: String, val target: Target)

/** Finds objects by name. Accents and case are ignored, and Greek letters may be spelled out ("alpha lyr"). */
class SkySearch(private val catalog: SkyCatalog, bodyNames: List<String>, kinds: Kinds) {
    class Kinds(val body: String, val constellation: String, val star: String)

    private class Entry(val result: SearchResult, val keys: List<String>)

    /** In the order equally good matches are listed: Solar System, constellations, stars by brightness, Messier. */
    private val entries: List<Entry> = buildList {
        for (body in Body.entries) {
            val name = bodyNames[body.ordinal]
            add(Entry(SearchResult(name, kinds.body, Target.SolarSystem(body)), listOf(normalize(name))))
        }
        for (c in catalog.constellations.sortedBy { it.name }) {
            add(Entry(SearchResult(c.name, kinds.constellation, Target.Constellation(c)), listOf(normalize(c.name))))
        }
        for (i in 0 until catalog.starCount) {
            val name = catalog.starName[i]
            val designation = catalog.starDesignation[i]
            if (name == null && designation == null) continue
            val detail = if (name != null && designation != null) "${kinds.star} · $designation" else kinds.star
            add(
                Entry(
                    SearchResult(catalog.starLabel(i), detail, Target.Star(i)),
                    listOfNotNull(name?.let(::normalize), designation?.let(::normalize)),
                ),
            )
        }
        for (d in catalog.deepSky) {
            val name = d.commonName.ifEmpty { d.id }
            add(
                Entry(
                    SearchResult(name, "${d.type} · ${d.id}", Target.DeepSky(d)),
                    listOf(normalize(name), normalize(d.id)),
                ),
            )
        }
    }

    private val starKind = kinds.star

    /** Best matches first. An empty query lists what is easiest to browse: planets and constellations. */
    fun find(query: String): List<SearchResult> {
        val q = normalize(query)
        if (q.isEmpty()) {
            return entries.map { it.result }.filter { it.target is Target.SolarSystem || it.target is Target.Constellation }
        }
        HIP.matchEntire(q)?.let { match ->
            val index = catalog.starHip.indexOf(match.groupValues[1].toIntOrNull() ?: -1)
            return if (index < 0) emptyList()
            else listOf(SearchResult(catalog.starLabel(index), starKind, Target.Star(index)))
        }
        return entries.mapNotNull { e -> e.keys.minOf { rank(it, q) }.takeIf { it < NO_MATCH }?.let { it to e.result } }
            .sortedBy { it.first } // stable, so the entry order decides between equals
            .take(MAX_RESULTS)
            .map { it.second }
    }

    private fun rank(key: String, q: String) = when {
        key == q -> 0
        key.startsWith(q) -> 1
        key.contains(" $q") -> 2
        q.length >= 3 && key.contains(q) -> 3
        else -> NO_MATCH
    }

    companion object {
        private const val NO_MATCH = 4
        private const val MAX_RESULTS = 60
        private val HIP = Regex("hip ?(\\d+)")
        private val MARKS = Regex("\\p{M}+")
        private val SPACES = Regex("\\s+")
        private val GREEK = (
            "α alpha β beta γ gamma δ delta ε epsilon ζ zeta η eta θ theta ι iota κ kappa λ lambda μ mu " +
                "ν nu ξ xi ο omicron π pi ρ rho σ sigma ς sigma τ tau υ upsilon φ phi χ chi ψ psi ω omega"
            ).split(' ').chunked(2).associate { (letter, name) -> letter[0] to name }

        fun normalize(s: String): String =
            Normalizer.normalize(s, Normalizer.Form.NFKD).replace(MARKS, "").lowercase()
                .map { GREEK[it] ?: it.toString() }.joinToString("")
                .replace(SPACES, " ").trim()
    }
}
