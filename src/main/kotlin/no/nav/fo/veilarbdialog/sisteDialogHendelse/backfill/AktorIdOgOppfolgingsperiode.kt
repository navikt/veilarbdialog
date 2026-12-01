package no.nav.fo.veilarbdialog.sisteDialogHendelse.backfill

import java.time.LocalDate

data class AktorIdOgOppfolgingsperiode(
    val aktorId: String,
    val oppfolgingsperiodeId: String,
    val sluttdato: LocalDate?,
)
