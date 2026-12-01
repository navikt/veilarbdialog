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
            select distinct on (so.aktorid)
                so.aktorid,
                so.sluttdato,
                so.periode_uuid,
                d.dialog_id,
                d.oppdatert
            from veilarbdialog.siste_oppfolgingsperiode so
                inner join veilarbdialog.dialog d on so.aktorid = d.aktor_id
                left join siste_dialoghendelse_sendt s ON so.aktorid = s.aktorid
            where s.aktorid IS NULL AND d.oppdatert < '2026-11-13 07:00:00.000000'
            order by so.aktorid, d.oppdatert desc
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
            aktorId = getString("so.aktorid"),
            oppfolgingsperiodeId = getString("so.periode_uuid"),
            sluttdato = getDate("so.sluttdato")?.toLocalDate()
        )
    }
}