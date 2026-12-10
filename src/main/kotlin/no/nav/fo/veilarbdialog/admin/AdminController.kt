package no.nav.fo.veilarbdialog.admin

import jakarta.ws.rs.ForbiddenException
import java.time.LocalDate
import no.nav.common.auth.context.AuthContextHolder
import no.nav.common.client.aktoroppslag.AktorOppslagClient
import no.nav.common.job.JobRunner
import no.nav.common.types.identer.Fnr
import no.nav.fo.veilarbdialog.admin.innsyn.BrukerdataUttrekk
import no.nav.fo.veilarbdialog.admin.innsyn.InnsynService
import no.nav.fo.veilarbdialog.service.KafkaRepubliseringService
import no.nav.poao.dab.spring_auth.IAuthService
import no.nav.poao.dab.spring_auth.TilgangsType
import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException

@RestController
@RequestMapping("/api/admin")
class AdminController(
    private val authContextHolder: AuthContextHolder,
    private val kafkaRepubliseringService: KafkaRepubliseringService,
    private val authService: IAuthService,
    private val aktorOppslagClient: AktorOppslagClient,
    private val innsynService: InnsynService,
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

    @PostMapping("/innsyn")
    fun hentInnsynsdata(@RequestBody innsynRequest: InnsynRequest): BrukerdataUttrekk {
        sjekkTilgangTilAdmin()
        val fnr = Fnr.ofValidFnr(innsynRequest.fnr)
        try {
            authService.sjekkTilgangTilPersonKjerneregler(fnr, TilgangsType.LESE)
        } catch (e: Exception) {
            log.warn("Veileder har ikke tilgang til bruker", e)
            authService.auditlog(false, authService.getLoggedInnUser(), fnr, "innsyn")
            throw ForbiddenException("Veileder har ikke tilgang til bruker")
        }
        authService.auditlog(true, authService.getLoggedInnUser(), fnr, "innsyn")

        val aktorId = aktorOppslagClient.hentAktorId(fnr) ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Fant ikke aktørId for innsendt fnr")
        return innsynService.hentBrukerdata(
            fnr = fnr,
            aktorId = aktorId,
            fraDato = innsynRequest.fraDato,
            tilDato = innsynRequest.tilDato,
        )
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

data class InnsynRequest(
    val fnr: String,
    val fraDato: LocalDate?,
    val tilDato: LocalDate?,
)
