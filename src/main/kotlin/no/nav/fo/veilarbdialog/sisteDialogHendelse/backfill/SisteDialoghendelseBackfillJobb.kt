package no.nav.fo.veilarbdialog.sisteDialogHendelse.backfill

import java.util.UUID
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock
import no.nav.common.json.JsonUtils
import no.nav.fo.veilarbdialog.db.dao.DialogDAO
import no.nav.fo.veilarbdialog.outbox.OutboxService
import no.nav.fo.veilarbdialog.sisteDialogHendelse.SisteDialogHendelse
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate

@Service
class SisteDialoghendelseBackfillJobb(
    private val dialogDAO: DialogDAO,
    private val outboxService: OutboxService,
    @Value("\${application.topic.ut.sisteDialogHendelse}")
    private val sisteDialogHendelseTopic: String,
    private val sisteDialoghendelseBackfillRepository: SisteDialoghendelseBackfillRepository,
    private val transactor: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(SisteDialoghendelseBackfillJobb::class.java)
    private val BATCH_SIZE = 500

    @Scheduled(cron = "0 */15 * * * *")
    @SchedulerLock(name = "backfill_siste_dialoghendelse_scheduledTask", lockAtMostFor = "PT10M")
    fun backfillSisteDialoghendelse() {
        log.info("Starter backfill av siste dialoghendelse")
        var currentOffset = 0
        while (true) {
            val sisteDialoghendelseIkkeSendt = sisteDialoghendelseBackfillRepository.hentAktoriderDerSisteDialoghendelseIkkeHarBlittSendt(
                offset = currentOffset,
                batchSize = BATCH_SIZE,
            )
            if (sisteDialoghendelseIkkeSendt.isEmpty()) {
                break
            }
            currentOffset += sisteDialoghendelseIkkeSendt.size

            log.info(
                "Backfill av siste dialoghendelse: CurrentOffset={} BatchSize={}",
                currentOffset,
                sisteDialoghendelseIkkeSendt.size
            )

            sisteDialoghendelseIkkeSendt.forEach { aktorIdOgOppfolgingsperiode ->
                try {
                    transactor.executeWithoutResult { _ ->
                        sendSisteDialoghendelse(aktorIdOgOppfolgingsperiode)
                    }
                } catch (e: Exception) {
                    log.error("Feil ved backfill for oppfolgingsperiodeId ${aktorIdOgOppfolgingsperiode.oppfolgingsperiodeId}", e)
                }
            }
        }
        log.info("Ferdig med backfill-kjøring, current offset: $currentOffset")
    }

    private fun sendSisteDialoghendelse(aktorIdOgOppfolgingsperiode: AktorIdOgOppfolgingsperiode) {
        log.info("Sender siste dialoghendelse for oppfolgingsperiodeId ${aktorIdOgOppfolgingsperiode.oppfolgingsperiodeId}")
        val aktivPeriodeId = if (aktorIdOgOppfolgingsperiode.sluttdato == null) {
            UUID.fromString(aktorIdOgOppfolgingsperiode.oppfolgingsperiodeId)
        } else {
            null
        }
        hentDialogerOgLagreIOutbox(aktorIdOgOppfolgingsperiode.aktorId, aktivPeriodeId)
        sisteDialoghendelseBackfillRepository.lagreSisteDialoghendelseSendt(aktorIdOgOppfolgingsperiode.aktorId)
        log.info("Har sendt siste dialoghendelse for oppfolgingsperiodeId ${aktorIdOgOppfolgingsperiode.oppfolgingsperiodeId}")
    }

    private fun hentDialogerOgLagreIOutbox(aktorId: String, aktivPeriodeId: UUID?) {
        if (aktivPeriodeId == null) {
            outboxService.lagreIOutbox(sisteDialogHendelseTopic, aktorId, null)
        } else {
            val dialoger = dialogDAO.hentDialogerForAktorId(aktorId)
            val sisteDialoghendelseMelding = SisteDialogHendelse.fromDialogMeldinger(dialoger, aktivPeriodeId)
            outboxService.lagreIOutbox(sisteDialogHendelseTopic, aktorId, sisteDialoghendelseMelding?.let { JsonUtils.toJson(it) })
        }
    }
}