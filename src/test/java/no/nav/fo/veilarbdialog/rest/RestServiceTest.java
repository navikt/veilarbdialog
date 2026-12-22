package no.nav.fo.veilarbdialog.rest;

import io.restassured.RestAssured;
import no.nav.common.json.JsonUtils;
import no.nav.fo.veilarbdialog.SpringBootTestBase;
import no.nav.fo.veilarbdialog.db.dao.DialogDAO;
import no.nav.fo.veilarbdialog.domain.Avsender;
import no.nav.fo.veilarbdialog.domain.DialogDTO;
import no.nav.fo.veilarbdialog.domain.HenvendelseDTO;
import no.nav.fo.veilarbdialog.domain.KafkaDialogEndringMelding;
import no.nav.fo.veilarbdialog.domain.NyMeldingDTO;
import no.nav.fo.veilarbdialog.mock_nav_modell.BrukerOptions;
import no.nav.fo.veilarbdialog.mock_nav_modell.MockBruker;
import no.nav.fo.veilarbdialog.mock_nav_modell.MockNavService;
import no.nav.fo.veilarbdialog.mock_nav_modell.MockVeileder;
import no.nav.fo.veilarbdialog.outbox.OutboxService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.emptyString;
import static org.hamcrest.Matchers.equalTo;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.nullable;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;


class RestServiceTest extends SpringBootTestBase {

    private static final String DIALOG_URL = "/veilarbdialog/api/dialog/{dialogId}";

    @Autowired
    private DialogDAO dialogDAO;

    @MockitoSpyBean
    private OutboxService outboxSpy;

    @Value("${application.topic.ut.endringPaaDialog}")
    private String endringPaaDialogTopic;

    MockVeileder veileder;
    MockBruker bruker;


    @BeforeEach
    public void before() {
        RestAssured.port = port;
        bruker = MockNavService.createHappyBruker();
        veileder = MockNavService.createVeileder(bruker);
    }

    @Test
    void veilederUtenTilgangTilKvpEnhetKanIkkeHenteEllerEndreDialog() {
        var dialog = opprettDialogFraBruker(true);
        var dialogId = Long.parseLong(dialog.getId());
        dialogTestService.hentDialog(veileder, dialogId);

        jdbcTemplate.update("update DIALOG set KONTORSPERRE_ENHET_ID = ? where DIALOG_ID = ?",
                "9999", dialogId);
        var før = dialogDAO.hentDialog(dialogId);

        veileder.createRequest().get(DIALOG_URL, dialogId)
                .then().statusCode(404).body(emptyString());

        for (String endepunkt : List.of("/les", "/venter_pa_svar/true", "/ferdigbehandlet/true")) {
            veileder.createRequest().put(DIALOG_URL + endepunkt, dialogId)
                    .then().statusCode(404).body(emptyString());
            assertThat(dialogDAO.hentDialog(dialogId))
                    .usingRecursiveComparison().isEqualTo(før);
        }
        // Opprettelsen skrev én melding per topic; de avviste kallene skal ikke skrive flere.
        verify(outboxSpy, times(2)).lagreIOutbox(anyString(), eq(bruker.getAktorId()), nullable(String.class));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void veilederKanHenteOgEndreDialogMedTilgang(boolean erUnderKvp) {
        var dialog = opprettDialogFraBruker(erUnderKvp);
        var dialogId = Long.parseLong(dialog.getId());

        veileder.createRequest().get(DIALOG_URL, dialogId)
                .then().statusCode(200).body("lest", equalTo(false));
        veileder.createRequest().put(DIALOG_URL + "/les", dialogId)
                .then().statusCode(200).body("lest", equalTo(true));

        var aktorId = bruker.getAktorId();
        var ubehandletSiden = LocalDateTime.ofInstant(
                dialogDAO.hentDialog(dialogId).getVenterPaNavSiden().toInstant(), ZoneId.systemDefault());
        veileder.createRequest().put(DIALOG_URL + "/venter_pa_svar/true", dialogId)
                .then().statusCode(200).body("venterPaSvar", equalTo(true));
        var ventendeSiden = LocalDateTime.ofInstant(
                dialogDAO.hentDialog(dialogId).getVenterPaSvarFraBrukerSiden().toInstant(), ZoneId.systemDefault());
        verify(outboxSpy).lagreIOutbox(endringPaaDialogTopic, aktorId,
                JsonUtils.toJson(new KafkaDialogEndringMelding(aktorId, ventendeSiden, ubehandletSiden)));

        veileder.createRequest().put(DIALOG_URL + "/ferdigbehandlet/true", dialogId)
                .then().statusCode(200).body("ferdigBehandlet", equalTo(true));
        verify(outboxSpy).lagreIOutbox(endringPaaDialogTopic, aktorId,
                JsonUtils.toJson(new KafkaDialogEndringMelding(aktorId, ventendeSiden, null)));
    }

    @Test
    void brukerKanHenteOgMarkereEgenKontorsperretDialogSomLest() {
        settBrukerUnderKvp();
        var dialog = dialogTestService.opprettDialogSomVeileder(veileder, bruker,
                new NyMeldingDTO().setTekst("tekst").setOverskrift("overskrift"));

        bruker.createRequest().get(DIALOG_URL, dialog.getId())
                .then().statusCode(200).body("lest", equalTo(false));
        bruker.createRequest().put(DIALOG_URL + "/les", dialog.getId())
                .then().statusCode(200).body("lest", equalTo(true));
    }

    private DialogDTO opprettDialogFraBruker(boolean erUnderKvp) {
        if (erUnderKvp) {
            settBrukerUnderKvp();
        }
        return dialogTestService.opprettDialogSomBruker(bruker,
                new NyMeldingDTO().setTekst("tekst").setOverskrift("overskrift"));
    }

    private void settBrukerUnderKvp() {
        BrukerOptions kvpOptions = bruker.getBrukerOptions().toBuilder().erUnderKvp(true).build();
        MockNavService.updateBruker(bruker, kvpOptions);
    }

    @Test
    void nyHenvendelse_dialogFinnesIkke_bruker() {
        String tekst = "tekst", overskrift = "overskrift";
        final NyMeldingDTO nyHenvendelse = new NyMeldingDTO()
                .setTekst(tekst)
                .setOverskrift(overskrift);

        final DialogDTO expected = new DialogDTO()
                .setOppfolgingsperiode(bruker.getOppfolgingsperiode())
                .setOverskrift(overskrift)
                .setSisteTekst(tekst)
                .setLest(true)
                .setFerdigBehandlet(true);

        final HenvendelseDTO henvendelseExpected = new HenvendelseDTO()
                .setTekst(tekst)
                .setLest(true)
                .setAvsender(Avsender.BRUKER);


        DialogDTO resultatDialog = bruker.createRequest()
                .body(nyHenvendelse)
                .post("/veilarbdialog/api/dialog")
                .then()
                .statusCode(200)
                .extract()
                .as(DialogDTO.class);
        HenvendelseDTO resultatHenvendelse = resultatDialog.getHenvendelser().get(0);

        assertThat(resultatDialog)
                .usingRecursiveComparison()
                .ignoringFields("opprettetDato", "sisteDato", "henvendelser", "id")
                .isEqualTo(expected);
        assertThat(resultatHenvendelse)
                .usingRecursiveComparison()
                .ignoringFields("sendt", "id", "dialogId")
                .isEqualTo(henvendelseExpected);
        assertThat(resultatDialog.getId()).isEqualTo(resultatHenvendelse.getDialogId());

    }

    @Test
    void nyHenvendelse_dialogFinnesIkke_veileder() {
        String tekst = "tekst", overskrift = "overskrift";
        final NyMeldingDTO nyHenvendelse = new NyMeldingDTO()
                .setTekst(tekst)
                .setOverskrift(overskrift);

        final DialogDTO expected = new DialogDTO()
                .setOppfolgingsperiode(bruker.getOppfolgingsperiode())
                .setOverskrift(overskrift)
                .setSisteTekst(tekst)
                .setLest(true)
                .setFerdigBehandlet(true);

        final HenvendelseDTO henvendelseExpected = new HenvendelseDTO()
                .setTekst(tekst)
                .setAvsender(Avsender.VEILEDER)
                .setAvsenderId(veileder.getNavIdent())
                .setLest(true);

        DialogDTO resultatDialog = veileder.createRequest()
                .body(nyHenvendelse)
                .post("/veilarbdialog/api/dialog?fnr={fnr}", bruker.getFnr())
                .then()
                .statusCode(200)
                .extract()
                .as(DialogDTO.class);
        HenvendelseDTO resultatHenvendelse = resultatDialog.getHenvendelser().get(0);

        assertThat(resultatDialog)
                .usingRecursiveComparison()
                .ignoringFields("opprettetDato", "sisteDato", "henvendelser", "id")
                .isEqualTo(expected);
        assertThat(resultatHenvendelse)
                .usingRecursiveComparison()
                .ignoringFields("sendt", "id", "dialogId")
                .isEqualTo(henvendelseExpected);

        assertThat(resultatDialog.getId()).isEqualTo(resultatHenvendelse.getDialogId());
    }

    @Test
    void sistOppdatert_brukerInnlogget_kunBrukerHarLest_returnererNull() {
        jdbcTemplate.update("insert into EVENT (EVENT_ID, DIALOGID, EVENT, AKTOR_ID, LAGT_INN_AV, TIDSPUNKT) values (0, 0, 'DIALOG_OPPRETTET', ?, ?, CURRENT_TIMESTAMP)", bruker.getAktorId(), bruker.getAktorId());

        bruker.createRequest()
                .param("aktorId", bruker.getAktorId())
                .get("/veilarbdialog/api/dialog/sistOppdatert")
                .then()
                .assertThat()
                .statusCode(200)
                .contentType(equalTo(MediaType.APPLICATION_JSON_VALUE))
                .body("sistOppdatert", equalTo(null));
    }

    @Test
    void sistOppdatert_veilederInnlogget_kunVeilederHarLest_returnererNull() {
        jdbcTemplate.update("insert into EVENT (EVENT_ID, DIALOGID, EVENT, AKTOR_ID, LAGT_INN_AV, TIDSPUNKT) values (0, 0, 'DIALOG_OPPRETTET', ?, ?, CURRENT_TIMESTAMP)", bruker.getAktorId(), veileder.getNavIdent());

        veileder.createRequest()
                .param("fnr", bruker.getFnr())
                .get("/veilarbdialog/api/dialog/sistOppdatert")
                .then()
                .assertThat()
                .statusCode(200)
                .contentType(equalTo(MediaType.APPLICATION_JSON_VALUE))
                .body("sistOppdatert", equalTo(null));
    }

    @Test
    void sistOppdatert_brukerInnlogget_veilederEndretSist_returnererTidspunkt() {
        Timestamp brukerLest = Timestamp.valueOf(LocalDateTime.now().minusHours(1));
        Timestamp veilederLest = Timestamp.valueOf(LocalDateTime.now());

        jdbcTemplate.update("insert into EVENT (EVENT_ID, DIALOGID, EVENT, AKTOR_ID, LAGT_INN_AV, TIDSPUNKT) values (0, 0, 'DIALOG_OPPRETTET', ?, ?, ?)", bruker.getAktorId(), bruker.getAktorId(), brukerLest);
        jdbcTemplate.update("insert into EVENT (EVENT_ID, DIALOGID, EVENT, AKTOR_ID, LAGT_INN_AV, TIDSPUNKT) values (1, 0, 'DIALOG_OPPRETTET', ?, ?, ?)", bruker.getAktorId(), veileder.getNavIdent(), veilederLest);

        bruker.createRequest()
                .param("aktorId", bruker.getAktorId())
                .get("/veilarbdialog/api/dialog/sistOppdatert")
                .then()
                .assertThat()
                .statusCode(200)
                .contentType(equalTo(MediaType.APPLICATION_JSON_VALUE))
                .body("sistOppdatert", equalTo(veilederLest.getTime()));
    }

    @Test
    void sistOppdatert_veilederInnlogget_brukerEndretSist_returnererTidspunkt() {
        Timestamp veilederLest = Timestamp.valueOf(LocalDateTime.now().minusHours(1));
        Timestamp brukerLest = Timestamp.valueOf(LocalDateTime.now());

        jdbcTemplate.update("insert into EVENT (EVENT_ID, DIALOGID, EVENT, AKTOR_ID, LAGT_INN_AV, TIDSPUNKT) values (0, 0, 'DIALOG_OPPRETTET', ?, ?, ?)", bruker.getAktorId(), veileder.getNavIdent(), veilederLest);
        jdbcTemplate.update("insert into EVENT (EVENT_ID, DIALOGID, EVENT, AKTOR_ID, LAGT_INN_AV, TIDSPUNKT) values (1, 0, 'DIALOG_OPPRETTET', ?, ?, ?)", bruker.getAktorId(), bruker.getAktorId(), brukerLest);

        veileder.createRequest()
                .param("fnr", bruker.getFnr())
                .get("/veilarbdialog/api/dialog/sistOppdatert")
                .then()
                .assertThat()
                .statusCode(200)
                .contentType(equalTo(MediaType.APPLICATION_JSON_VALUE))
                .body("sistOppdatert", equalTo(brukerLest.getTime()));
    }
}
