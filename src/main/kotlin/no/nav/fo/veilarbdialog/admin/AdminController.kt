package no.nav.fo.veilarbdialog.admin

import jakarta.ws.rs.ForbiddenException
import no.nav.common.auth.context.AuthContextHolder
import no.nav.common.job.JobRunner
import no.nav.fo.veilarbdialog.service.KafkaRepubliseringService
import no.nav.poao.dab.spring_auth.IAuthService
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController

@RestController
@RequestMapping("/api/admin")
class AdminController(
    private val authContextHolder: AuthContextHolder,
    private val kafkaRepubliseringService: KafkaRepubliseringService,
    private val authService: IAuthService,
) {
    private val log = LoggerFactory.getLogger(AdminController::class.java)

    companion object {
        // Noe galt med sjekken som gjør at namespace kommer med
        const val POAO_ADMIN = "poao:poao-admin"
    }

    @PostMapping("/republiser/endring-paa-dialog")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun republiserDialogerPaaKafka() {
        sjekkTilgangTilAdmin()
        JobRunner.runAsync(
            "republiser-endring-paa-dialog",
            kafkaRepubliseringService::republiserEndringPaaDialogMeldingerForBrukereMedAktivDialog,
        )
    }

    @PostMapping("/republiser/endring-paa-dialog/bruker")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    fun republiserDialogerPaaKafkaForAktor(@RequestBody request: RepubliserForBrukerRequest) {
        sjekkTilgangTilAdmin()
        JobRunner.runAsync(
            "republiser-endring-paa-dialog-en-bruker",
        ) { kafkaRepubliseringService.republiserEndringPaaDialogMeldingerForBruker(request.aktorId) }
    }

    private fun sjekkTilgangTilAdmin() {
        if (!authContextHolder.erInternBruker()) {
            val rolle = authContextHolder.role.map { it.name }.orElse("")
            log.warn("Må være internBruker for å bruke admin, var; $rolle")
            throw ForbiddenException("Må være internbruker")
        }
        // Poao-admin krever at man er medlem i en begrenset entra-gruppe
        authService.sjekkAtApplikasjonErIAllowList(listOf(POAO_ADMIN))
    }
}

@JvmRecord
data class RepubliserForBrukerRequest(val aktorId: String)