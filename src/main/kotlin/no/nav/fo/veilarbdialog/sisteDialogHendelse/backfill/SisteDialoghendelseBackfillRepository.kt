package no.nav.fo.veilarbdialog.sisteDialogHendelse.backfill

import java.sql.ResultSet
import kotlin.collections.mapOf
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate
import org.springframework.stereotype.Repository

@Repository
class SisteDialoghendelseBackfillRepository(
    private val jdbc: NamedParameterJdbcTemplate
) {
    fun hentAktoriderDerSisteDialoghendelseIkkeHarBlittSendt(offset: Int, batchSize: Int): List<AktorIdOgOppfolgingsperiode> {
        return jdbc.query("""
            select so.aktorid as aktor_id,
                so.periode_uuid as oppfolgingsperiode_id
            from siste_oppfolgingsperiode so
                inner join dialog d on so.aktorid = d.aktor_id
                left join siste_dialoghendelse_sendt s ON so.aktorid = s.aktorid
            where s.aktorid IS NULL and so.sluttdato is null
                group by so.aktorid, so.periode_uuid
                having max(d.oppdatert) < '2026-11-13 20:00:00'
                order by so.aktorid
            OFFSET :offset ROWS FETCH NEXT :batchSize ROWS ONLY
        """.trimIndent(),
            mapOf(
                "offset" to offset,
                "batchSize" to batchSize
            ),
        ) { rs, _ -> rs.toAktorIdOgOppfolgingsperiode() }
    }

    fun lagreSisteDialoghendelseSendt(aktorId: String) {
        val sql = """
            INSERT INTO siste_dialoghendelse_sendt (aktorid)
            VALUES (:aktorid)
        """.trimIndent()
        jdbc.update(sql, mapOf("aktorid" to aktorId))
    }

    private fun ResultSet.toAktorIdOgOppfolgingsperiode(): AktorIdOgOppfolgingsperiode {
        return AktorIdOgOppfolgingsperiode(
            aktorId = getString("aktor_id"),
            oppfolgingsperiodeId = getString("oppfolgingsperiode_id"),
        )
    }
}