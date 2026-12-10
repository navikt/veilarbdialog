package no.nav.fo.veilarbdialog.admin.innsyn

import java.time.LocalDate
import no.nav.common.types.identer.AktorId
import no.nav.common.types.identer.Fnr
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional

@Service
class InnsynService(
    private val innsynDao: InnsynDao,
) {
    // REPEATABLE_READ gir et konsistent øyeblikksbilde på tvers av tabellene
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    fun hentBrukerdata(
        fnr: Fnr,
        aktorId: AktorId,
        fraDato: LocalDate?,
        tilDato: LocalDate?,
    ): BrukerdataUttrekk {
        val tidsrom = Tidsrom(
            fra = fraDato?.atStartOfDay(),
            tilEksklusiv = tilDato?.plusDays(1)?.atStartOfDay(),
        )
        return BrukerdataUttrekk(
            ident = fnr.get(),
            tabeller = listOf(
                innsynDao.hentDialog(aktorId, tidsrom),
                innsynDao.hentDialogEgenskap(aktorId, tidsrom),
                innsynDao.hentEskaleringsvarsel(aktorId, tidsrom),
                innsynDao.hentEvent(aktorId, tidsrom),
                innsynDao.hentHenvendelse(aktorId, tidsrom),
                innsynDao.hentKladd(aktorId, tidsrom),
                innsynDao.hentMinSideVarsel(aktorId, fnr, tidsrom),
                innsynDao.hentParagraf8Varsel(aktorId, tidsrom),
            ),
        )
    }
}