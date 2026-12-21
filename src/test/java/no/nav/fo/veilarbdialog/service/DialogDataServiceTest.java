package no.nav.fo.veilarbdialog.service;

import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.PlainJWT;
import no.nav.common.auth.context.AuthContext;
import no.nav.common.auth.context.AuthContextHolderThreadLocal;
import no.nav.common.auth.context.UserRole;
import no.nav.common.types.identer.Fnr;
import no.nav.fo.veilarbdialog.SpringBootTestBase;
import no.nav.fo.veilarbdialog.clients.dialogvarsler.DialogVarslerClient;
import no.nav.fo.veilarbdialog.db.dao.DialogDAO;
import no.nav.fo.veilarbdialog.domain.DialogDTO;
import no.nav.fo.veilarbdialog.domain.DialogData;
import no.nav.fo.veilarbdialog.domain.NyMeldingDTO;
import no.nav.fo.veilarbdialog.domain.Person;
import no.nav.fo.veilarbdialog.mock_nav_modell.BrukerOptions;
import no.nav.fo.veilarbdialog.mock_nav_modell.MockBruker;
import no.nav.fo.veilarbdialog.mock_nav_modell.MockNavService;
import no.nav.fo.veilarbdialog.mock_nav_modell.MockVeileder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static no.nav.common.auth.Constants.AAD_NAV_IDENT_CLAIM;
import static no.nav.common.auth.Constants.AZURE_OID_CLAIM;
import static no.nav.common.test.auth.AuthTestUtils.TEST_AUDIENCE;
import static no.nav.common.test.auth.AuthTestUtils.TEST_ISSUER;
import static no.nav.fo.veilarbdialog.clients.dialogvarsler.DialogVarslerClient.EventType.NY_DIALOGMELDING_FRA_NAV_TIL_BRUKER;
import static no.nav.fo.veilarbdialog.mock_nav_modell.MockNavService.NAV_CONTEXT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.transaction.TransactionDefinition.PROPAGATION_REQUIRES_NEW;


class DialogDataServiceTest extends SpringBootTestBase {

    @Autowired
    TransactionTemplate transactionTemplate;

    @Autowired
    PlatformTransactionManager transactionManager;

    @Autowired
    DialogDAO dialogDAO;

    @MockitoBean
    DialogVarslerClient dialogVarslerClient;

    MockBruker bruker;
    MockVeileder brukersVeileder;
    MockVeileder veilederNasjonalTilgang;
    MockVeileder tilfeldigVeileder;

    @BeforeEach
    void setupL() {
        bruker = MockNavService.createHappyBruker();
        brukersVeileder = MockNavService.createVeileder(bruker);
        veilederNasjonalTilgang = MockNavService.createNKS();
        tilfeldigVeileder = MockNavService.createVeileder();
    }

    @Test
    void pleaseSerDenNyeMeldingenOgOppdatertStatusVedVarsling() throws Exception {
        when(unleash.isEnabled("veilarbdialog.dialogvarsling")).thenReturn(true);
        var fnr = Fnr.of(bruker.getFnr());
        var refetch = new TransactionTemplate(transactionManager);
        refetch.setPropagationBehavior(PROPAGATION_REQUIRES_NEW);
        record Varslingsobservasjon(Thread tråd, List<DialogData> dialoger) {}
        var observasjonVedVarsling = new CompletableFuture<Varslingsobservasjon>();
        doAnswer(invocation -> {
            var dialoger = refetch.execute(status -> dialogDAO.hentDialogerForAktorId(bruker.getAktorId()));
            observasjonVedVarsling.complete(new Varslingsobservasjon(Thread.currentThread(), dialoger));
            return null;
        }).when(dialogVarslerClient).varsleLyttere(fnr, NY_DIALOGMELDING_FRA_NAV_TIL_BRUKER);

        AuthContextHolderThreadLocal.instance().withContext(veilederContext(), () ->
                transactionTemplate.executeWithoutResult(status -> {
                    opprettMeldingSomVeileder();
                    verifyNoInteractions(dialogVarslerClient);
                }));

        var observasjon = observasjonVedVarsling.get(5, TimeUnit.SECONDS);
        assertThat(observasjon.tråd()).isNotSameAs(Thread.currentThread());
        verify(dialogVarslerClient).varsleLyttere(fnr, NY_DIALOGMELDING_FRA_NAV_TIL_BRUKER);
        assertThat(observasjon.dialoger()).singleElement().satisfies(dialog -> {
            assertThat(dialog.getHenvendelser()).singleElement()
                    .satisfies(melding -> assertThat(melding.getTekst()).isEqualTo("Ny melding"));
            assertThat(dialog.getVenterPaSvarFraBrukerSiden()).isNotNull();
        });
    }

    @Test
    void pleaseVarslesIkkeVedRollback() {
        when(unleash.isEnabled("veilarbdialog.dialogvarsling")).thenReturn(true);

        AuthContextHolderThreadLocal.instance().withContext(veilederContext(), () ->
                transactionTemplate.executeWithoutResult(status -> {
                    opprettMeldingSomVeileder();
                    status.setRollbackOnly();
                }));

        await().during(Duration.ofMillis(300)).atMost(Duration.ofSeconds(2))
                .untilAsserted(() -> verifyNoInteractions(dialogVarslerClient));
    }

    private void opprettMeldingSomVeileder() {
        var melding = new NyMeldingDTO().setTekst("Ny melding")
                .setOverskrift("Ny dialog")
                .setVenterPaaSvarFraBruker(true);
        dialogDataService.opprettMelding(melding, Person.fnr(bruker.getFnr()), false);
    }

    private AuthContext veilederContext() {
        var navIdent = brukersVeileder.getNavIdent();
        var claims = new JWTClaimsSet.Builder()
                .subject(navIdent)
                .audience(TEST_AUDIENCE)
                .issuer(TEST_ISSUER)
                .claim(AAD_NAV_IDENT_CLAIM, navIdent)
                .claim(AZURE_OID_CLAIM, NAV_CONTEXT.getNavAnsatt().get(navIdent).getAzureObjectId().toString())
                .build();
        return new AuthContext(UserRole.INTERN, new PlainJWT(claims));
    }

    @Test
    void opprettDialog_kontorsperrePaBruker_returnererKontorsperretDialogAvhengigAvTilgang() {

        NyMeldingDTO nyHenvendelse = new NyMeldingDTO()
                .setTekst("tekst")
                .setOverskrift("overskrift");

        DialogDTO dialogUtenomKvp = brukersVeileder.createRequest()
                .body(nyHenvendelse)
                .post("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(200)
                .extract()
                .as(DialogDTO.class);

        BrukerOptions brukerOptionsKvp = bruker.getBrukerOptions().toBuilder().erUnderKvp(true).build();
        MockNavService.updateBruker(bruker, brukerOptionsKvp);

        DialogDTO dialogUnderKvp = brukersVeileder.createRequest()
                .body(nyHenvendelse)
                .post("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(200)
                .extract()
                .as(DialogDTO.class);

        List<DialogDTO> synligeDialogerForVeilederMedNasjonalTilgang = veilederNasjonalTilgang.createRequest()
                .get("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList(".", DialogDTO.class);

        assertThat(synligeDialogerForVeilederMedNasjonalTilgang).hasSize(1).containsOnly(dialogUtenomKvp);

        List<DialogDTO> synligeDialogerForBrukersVeileder = brukersVeileder.createRequest()
                .get("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(200)
                .extract()
                .jsonPath()
                .getList(".", DialogDTO.class);
        assertThat(synligeDialogerForBrukersVeileder).hasSize(2);
    }

    @Test
    void opprettMelding_brukerManglerTilgangTilPerson_Forbidden403() {

        BrukerOptions brukerOptionsKvp = bruker.getBrukerOptions().toBuilder().erUnderKvp(true).build();
        MockNavService.updateBruker(bruker, brukerOptionsKvp);

        NyMeldingDTO nyHenvendelse = new NyMeldingDTO()
                .setTekst("tekst")
                .setOverskrift("overskrift");


        tilfeldigVeileder.createRequest()
                .body(nyHenvendelse)
                .post("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(403);
    }

    @Test
    void publicMetoder_sjekkerOmBrukerHarTilgang() {

        BrukerOptions brukerOptionsKvp = bruker.getBrukerOptions().toBuilder().erUnderKvp(true).build();
        MockNavService.updateBruker(bruker, brukerOptionsKvp);

        NyMeldingDTO nyHenvendelse = new NyMeldingDTO()
                .setTekst("tekst")
                .setOverskrift("overskrift")
                .setAktivitetId("12345");

        DialogDTO dialogUnderKvp = brukersVeileder.createRequest()
                .body(nyHenvendelse)
                .post("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(200)
                .extract()
                .as(DialogDTO.class);


        tilfeldigVeileder.createRequest()
                .get("/veilarbdialog/api/dialog/{dialogId}", dialogUnderKvp.getId())
                .then()
                .statusCode(403);

        tilfeldigVeileder.createRequest()
                .get("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(403);

        tilfeldigVeileder.createRequest()
                .put("/veilarbdialog/api/dialog/{dialogId}/les", dialogUnderKvp.getId())
                .then()
                .statusCode(403);

    }

}
