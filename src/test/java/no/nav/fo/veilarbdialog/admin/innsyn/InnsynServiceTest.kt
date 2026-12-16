package no.nav.fo.veilarbdialog.admin.innsyn

import java.time.LocalDate
import no.nav.common.types.identer.Fnr
import no.nav.fo.veilarbdialog.SpringBootTestBase
import no.nav.fo.veilarbdialog.eskaleringsvarsel.dto.StartEskaleringDto
import no.nav.fo.veilarbdialog.mock_nav_modell.MockBruker
import no.nav.fo.veilarbdialog.mock_nav_modell.MockNavService
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

internal class InnsynServiceTest(
    @Autowired private val innsynService: InnsynService,
) : SpringBootTestBase() {

    @Test
    fun `skal hente alle tabeller med kolonner og rader for bruker`() {
        val bruker = MockNavService.createHappyBruker()
        val annenBruker = MockNavService.createHappyBruker()
        startEskalering(bruker)
        startEskalering(annenBruker)
        jdbcTemplate.update(
            "insert into paragraf8varsel (uuid, aktorid, sendt) values (?, ?, current_timestamp)",
            "uuid-1", bruker.aktorId,
        )

        val uttrekk = innsynService.hentBrukerdata(Fnr.of(bruker.fnr), bruker.aktorIdAsAktorId, null, null)

        assertThat(uttrekk.ident).isEqualTo(bruker.fnr)
        assertThat(uttrekk.tabeller.map { it.navn }).containsExactly(
            "dialog", "dialog_egenskap", "eskaleringsvarsel", "event",
            "henvendelse", "kladd", "min_side_varsel", "paragraf8varsel",
        )
        val tabeller = uttrekk.tabeller.associateBy { it.navn }
        assertThat(tabeller.getValue("dialog").rader).hasSize(1)
        assertThat(tabeller.getValue("dialog").kolonner).contains("dialog_id", "aktor_id", "overskrift")
        assertThat(tabeller.getValue("dialog_egenskap").rader).hasSize(1)
        assertThat(tabeller.getValue("eskaleringsvarsel").rader).hasSize(1)
        assertThat(tabeller.getValue("event").rader).isNotEmpty()
        assertThat(tabeller.getValue("henvendelse").rader).hasSize(1)
        assertThat(tabeller.getValue("kladd").rader).isEmpty()
        assertThat(tabeller.getValue("kladd").kolonner).contains("aktor_id", "tekst")
        assertThat(tabeller.getValue("min_side_varsel").rader).hasSize(1)
        assertThat(tabeller.getValue("paragraf8varsel").rader).hasSize(1)
        uttrekk.tabeller.forEach { tabell ->
            tabell.rader.forEach { assertThat(it.size()).isEqualTo(tabell.kolonner.size) }
        }
        val aktorIdIndeks = tabeller.getValue("dialog").kolonner.indexOf("aktor_id")
        assertThat(tabeller.getValue("dialog").rader.single().get(aktorIdIndeks).asString()).isEqualTo(bruker.aktorId)
    }

    @Test
    fun `skal filtrere bort data utenfor tidsrom`() {
        val bruker = MockNavService.createHappyBruker()
        startEskalering(bruker)
        val idag = LocalDate.now()

        val iTidsrom = innsynService.hentBrukerdata(Fnr.of(bruker.fnr), bruker.aktorIdAsAktorId, idag, idag)
        val etterTidsrom = innsynService.hentBrukerdata(Fnr.of(bruker.fnr), bruker.aktorIdAsAktorId, idag.plusDays(1), null)
        val foerTidsrom = innsynService.hentBrukerdata(Fnr.of(bruker.fnr), bruker.aktorIdAsAktorId, null, idag.minusDays(1))

        assertThat(iTidsrom.tabeller.filter { it.navn != "kladd" && it.navn != "paragraf8varsel" })
            .allSatisfy { assertThat(it.rader).isNotEmpty() }
        assertThat(etterTidsrom.tabeller).allSatisfy { assertThat(it.rader).isEmpty() }
        assertThat(foerTidsrom.tabeller).allSatisfy { assertThat(it.rader).isEmpty() }
    }

    private fun startEskalering(bruker: MockBruker) {
        val veileder = MockNavService.createVeileder(bruker)
        dialogTestService.startEskalering(
            veileder,
            StartEskaleringDto(Fnr.of(bruker.fnr), "begrunnelse", "overskrift", "tekst", null),
        )
    }
}
