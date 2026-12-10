package no.nav.fo.veilarbdialog.admin.innsyn

import java.math.BigDecimal
import java.sql.ResultSet
import java.sql.Timestamp
import java.time.LocalDateTime
import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.Fnr
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.jdbc.core.ResultSetExtractor
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.JsonNodeFactory

data class Tidsrom(
    val fra: LocalDateTime?,
    val tilEksklusiv: LocalDateTime?,
)

@Repository
class InnsynDao(jdbcTemplate: JdbcTemplate) {

    private val template = NamedParameterJdbcTemplate(
        JdbcTemplate(requireNotNull(jdbcTemplate.dataSource)).apply { fetchSize = 1000 }
    )

    fun hentDialog(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "dialog",
        sql = """
            select d.* from dialog d
            where d.aktor_id = :aktorId
            ${dialogFilter(tidsrom)}
            order by d.dialog_id
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    fun hentDialogEgenskap(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "dialog_egenskap",
        sql = """
            select de.* from dialog_egenskap de
            join dialog d on d.dialog_id = de.dialog_id
            where d.aktor_id = :aktorId
            ${dialogFilter(tidsrom)}
            order by de.dialog_id
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    fun hentEskaleringsvarsel(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "eskaleringsvarsel",
        sql = """
            select e.* from eskaleringsvarsel e
            where e.aktor_id = :aktorId
            ${overlapp(tidsrom, start = "e.opprettet_dato", slutt = "coalesce(e.avsluttet_dato, e.opprettet_dato)")}
            order by e.id
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    fun hentEvent(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "event",
        sql = """
            select ev.* from event ev
            where ev.aktor_id = :aktorId
            ${overlapp(tidsrom, start = "ev.tidspunkt", slutt = "ev.tidspunkt")}
            order by ev.event_id
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    fun hentHenvendelse(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "henvendelse",
        sql = """
            select h.* from henvendelse h
            join dialog d on d.dialog_id = h.dialog_id
            where d.aktor_id = :aktorId
            ${overlapp(tidsrom, start = "h.sendt", slutt = "h.sendt")}
            order by h.henvendelse_id
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    fun hentKladd(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "kladd",
        sql = """
            select k.* from kladd k
            where k.aktor_id = :aktorId
            ${overlapp(tidsrom, start = "coalesce(k.opprettet, k.oppdatert)", slutt = "coalesce(k.oppdatert, k.opprettet)")}
            order by k.rowid
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    // Varsler kobles både via fnr og via aktørId (dialog/eskaleringsvarsel), slik at vi også får med varsler sendt på en tidligere ident
    fun hentMinSideVarsel(aktorId: AktorId, fnr: Fnr, tidsrom: Tidsrom) = hentTabell(
        navn = "min_side_varsel",
        sql = """
            select m.* from min_side_varsel m
            where m.varsel_id in (
                select varsel_id from min_side_varsel where foedselsnummer = :fnr
                union
                select mp.varsel_id from min_side_varsel_dialog_mapping mp
                join dialog d on d.dialog_id = mp.dialog_id
                where d.aktor_id = :aktorId
                union
                select e.tilhorende_minside_varsel from eskaleringsvarsel e
                where e.aktor_id = :aktorId and e.tilhorende_minside_varsel is not null
            )
            ${overlapp(tidsrom, start = "m.opprettet", slutt = "coalesce(m.oppdatert, m.opprettet)")}
            order by m.opprettet
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
        ekstraParametere = mapOf("fnr" to fnr.get()),
    )

    fun hentParagraf8Varsel(aktorId: AktorId, tidsrom: Tidsrom) = hentTabell(
        navn = "paragraf8varsel",
        sql = """
            select p.* from paragraf8varsel p
            where p.aktorid = :aktorId
            ${overlapp(tidsrom, start = "p.sendt", slutt = "coalesce(p.deaktivert, p.sendt)")}
            order by p.sendt
        """,
        aktorId = aktorId,
        tidsrom = tidsrom,
    )

    private fun dialogFilter(tidsrom: Tidsrom) =
        overlapp(tidsrom, start = "coalesce(d.opprettet_dato, d.oppdatert)", slutt = "d.oppdatert")

    // Radens levetid [start, slutt] overlapper med [fra, tilEksklusiv). Betingelser legges bare til når datoen er satt, så planleggeren får enklest mulig spørring.
    private fun overlapp(tidsrom: Tidsrom, start: String, slutt: String) = buildString {
        if (tidsrom.fra != null) append(" and $slutt >= :fra")
        if (tidsrom.tilEksklusiv != null) append(" and $start < :tilEksklusiv")
    }

    private fun hentTabell(
        navn: String,
        sql: String,
        aktorId: AktorId,
        tidsrom: Tidsrom,
        ekstraParametere: Map<String, Any> = emptyMap(),
    ): TabellUttrekk {
        val params = buildMap {
            put("aktorId", aktorId.get())
            tidsrom.fra?.let { put("fra", it) }
            tidsrom.tilEksklusiv?.let { put("tilEksklusiv", it) }
            putAll(ekstraParametere)
        }
        return requireNotNull(template.query(sql.trimIndent(), params, tilTabellUttrekk(navn)))
    }

    private fun tilTabellUttrekk(navn: String) = ResultSetExtractor { rs ->
        val metaData = rs.metaData
        val antallKolonner = metaData.columnCount
        val kolonner = (1..antallKolonner).map { metaData.getColumnLabel(it) }
        val rader = buildList {
            while (rs.next()) {
                add(rs.tilArrayNode(antallKolonner))
            }
        }
        TabellUttrekk(navn = navn, kolonner = kolonner, rader = rader)
    }

    private fun ResultSet.tilArrayNode(antallKolonner: Int): ArrayNode {
        val rad = JsonNodeFactory.instance.arrayNode(antallKolonner)
        for (i in 1..antallKolonner) {
            when (val verdi = getObject(i)) {
                null -> rad.addNull()
                is String -> rad.add(verdi)
                is Boolean -> rad.add(verdi)
                is Short -> rad.add(verdi.toInt())
                is Int -> rad.add(verdi)
                is Long -> rad.add(verdi)
                is BigDecimal -> rad.add(verdi)
                is Timestamp -> rad.add(verdi.toLocalDateTime().toString())
                else -> rad.add(verdi.toString())
            }
        }
        return rad
    }
}
