package no.nav.fo.veilarbdialog.service.exceptions;

import lombok.Getter;
import lombok.RequiredArgsConstructor;

@Getter
@RequiredArgsConstructor
public class DialogIkkeFunnetException extends RuntimeException {
    private final long dialogId;
}
