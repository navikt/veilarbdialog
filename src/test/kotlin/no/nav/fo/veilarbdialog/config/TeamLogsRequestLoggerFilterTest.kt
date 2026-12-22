package no.nav.fo.veilarbdialog.config

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import no.nav.common.types.identer.NavIdent
import no.nav.fo.veilarbdialog.config.EnhanceTeamLogsFilter.TEAMLOGS_ER_INTERN_BRUKER
import no.nav.fo.veilarbdialog.config.EnhanceTeamLogsFilter.TEAMLOGS_INNLOGGET_BRUKER_IDENT
import no.nav.poao.dab.spring_auth.IAuthService
import no.nav.util.TeamLog.teamLog
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.`when`
import org.mockito.Mockito.mock
import org.slf4j.Logger.ROOT_LOGGER_NAME
import org.slf4j.LoggerFactory
import org.slf4j.MDC
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.mock.web.MockHttpServletResponse

class TeamLogsRequestLoggerFilterTest {

    @Test
    fun `ident logges bare til team-logs`() {
        val ident = NavIdent.of("Z123456")
        val authService = mock(IAuthService::class.java)
        `when`(authService.getLoggedInnUser()).thenReturn(ident)
        val enhanceFilter = EnhanceTeamLogsFilter(authService)
        val teamLogFilter = TeamLogsRequestLoggerFilter()
        val teamLogger = teamLog as Logger
        val teamAppender = ListAppender<ILoggingEvent>()
        val vanligLogger = LoggerFactory.getLogger(TeamLogsRequestLoggerFilterTest::class.java)
        val rootLogger = LoggerFactory.getLogger(ROOT_LOGGER_NAME) as Logger
        val vanligAppender = object : ListAppender<ILoggingEvent>() {
            override fun append(event: ILoggingEvent) {
                if (event.loggerName == vanligLogger.name || event.loggerName == teamLogger.name) {
                    event.prepareForDeferredProcessing()
                    super.append(event)
                }
            }
        }
        teamAppender.start()
        vanligAppender.start()
        teamLogger.addAppender(teamAppender)
        rootLogger.addAppender(vanligAppender)

        try {
            teamLogFilter.doFilter(MockHttpServletRequest("GET", "/api/dialog"), MockHttpServletResponse()) { request, response ->
                enhanceFilter.doFilter(request, response) { _, _ ->
                    vanligLogger.info("Behandler forespørsel")
                }
            }

            assertThat(teamAppender.list.map { it.formattedMessage })
                .singleElement()
                .asString()
                .contains("innloggetIdent=${ident.get()}")
            assertThat(vanligAppender.list.map { it.formattedMessage }).containsExactly("Behandler forespørsel")
            assertThat(vanligAppender.list.single().getMDCPropertyMap())
                .doesNotContainKey(TEAMLOGS_INNLOGGET_BRUKER_IDENT)
                .doesNotContainValue(ident.get())
        } finally {
            teamLogger.detachAppender(teamAppender)
            rootLogger.detachAppender(vanligAppender)
            teamAppender.stop()
            vanligAppender.stop()
            MDC.remove(TEAMLOGS_ER_INTERN_BRUKER)
            MDC.remove(TEAMLOGS_INNLOGGET_BRUKER_IDENT)
        }
    }
}
