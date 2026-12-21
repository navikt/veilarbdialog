package no.nav.fo.veilarbdialog.service;

import lombok.RequiredArgsConstructor;
import no.nav.common.types.identer.Fnr;
import no.nav.fo.veilarbdialog.clients.dialogvarsler.DialogVarslerClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

@Component
@RequiredArgsConstructor
class DialogVarslingLytter {
    private final DialogVarslerClient dialogVarslerClient;

    record DialogVarslingBestilt(Fnr fnr, DialogVarslerClient.EventType eventType) {}

    // Please-klienten trenger innlogget brukers auth-kontekst, så lytteren må være synkron.
    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void varsleEtterCommit(DialogVarslingBestilt event) {
        dialogVarslerClient.varsleLyttere(event.fnr(), event.eventType());
    }
}
