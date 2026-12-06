package com.captus.api.domain.user.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.captus.api.domain.user.exception.InvalidOauthStateException;
import com.captus.api.domain.user.type.OauthProvider;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.ObjectInputStream;
import java.io.ObjectOutputStream;
import java.io.Serializable;
import java.util.Base64;
import java.util.Collections;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;

class OauthStateServiceTest {

    private final OauthStateService service = new OauthStateService();

    @Test
    void issuesUrlSafeStateFromThirtyTwoRandomBytes() {
        MockHttpSession session = new MockHttpSession();

        String state = service.issue(session, OauthProvider.CHZZK);

        assertThat(Base64.getUrlDecoder().decode(state)).hasSize(32);
        assertThat(state).doesNotContain("=");
    }

    @Test
    void storesOnlyOneSerializablePendingState() {
        MockHttpSession session = new MockHttpSession();
        service.issue(session, OauthProvider.CHZZK);

        assertThat(Collections.list(session.getAttributeNames())).hasSize(1);
        String attributeName = session.getAttributeNames().nextElement();
        assertThat(session.getAttribute(attributeName)).isInstanceOf(Serializable.class);
    }

    @Test
    void replacesPreviousIssueWithLatestState() {
        MockHttpSession session = new MockHttpSession();
        service.issue(session, OauthProvider.CHZZK);

        String secondState = service.issue(session, OauthProvider.KAKAO);

        service.validateAndConsume(session, OauthProvider.KAKAO, secondState);
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.KAKAO, secondState))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsPreviousStateAfterReplacement() {
        MockHttpSession session = new MockHttpSession();
        String firstState = service.issue(session, OauthProvider.CHZZK);
        service.issue(session, OauthProvider.KAKAO);

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, firstState))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void consumesMatchingStateOnlyOnce() {
        MockHttpSession session = new MockHttpSession();
        String state = service.issue(session, OauthProvider.CHZZK);

        service.validateAndConsume(session, OauthProvider.CHZZK, state);

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, state))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsStateForDifferentProviderAndConsumesIt() {
        MockHttpSession session = new MockHttpSession();
        String state = service.issue(session, OauthProvider.CHZZK);

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.KAKAO, state))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, state))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsMismatchingStateAndConsumesIt() {
        MockHttpSession session = new MockHttpSession();
        String state = service.issue(session, OauthProvider.CHZZK);

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "different-state"))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, state))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsNullReceivedStateAndConsumesIt() {
        MockHttpSession session = new MockHttpSession();
        String state = service.issue(session, OauthProvider.CHZZK);

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, null))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, state))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsNullSuppliedProviderAndConsumesState() {
        MockHttpSession session = new MockHttpSession();
        String state = service.issue(session, OauthProvider.CHZZK);

        assertThatThrownBy(() -> service.validateAndConsume(session, null, state))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, state))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsMalformedStoredTypeAndConsumesIt() {
        MockHttpSession session = new MockHttpSession();
        service.issue(session, OauthProvider.CHZZK);
        String attributeName = session.getAttributeNames().nextElement();
        session.setAttribute(attributeName, "malformed-state");

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThat(session.getAttribute(attributeName)).isNull();
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsPendingStateWithNullProviderAndConsumesIt() {
        MockHttpSession session = new MockHttpSession();
        service.issue(session, OauthProvider.CHZZK);
        String attributeName = session.getAttributeNames().nextElement();
        session.setAttribute(
                attributeName, new OauthStateService.PendingOauth(null, "state"));

        assertThatThrownBy(() -> service.validateAndConsume(session, null, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThat(session.getAttribute(attributeName)).isNull();
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsPendingStateWithNullStateAndConsumesIt() {
        MockHttpSession session = new MockHttpSession();
        service.issue(session, OauthProvider.CHZZK);
        String attributeName = session.getAttributeNames().nextElement();
        session.setAttribute(
                attributeName, new OauthStateService.PendingOauth(OauthProvider.CHZZK, null));

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
        assertThat(session.getAttribute(attributeName)).isNull();
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void validatesSerializedPendingStateOnce() throws Exception {
        OauthStateService.PendingOauth pending =
                new OauthStateService.PendingOauth(OauthProvider.CHZZK, "state");
        byte[] serialized;
        try (ByteArrayOutputStream bytes = new ByteArrayOutputStream();
                ObjectOutputStream output = new ObjectOutputStream(bytes)) {
            output.writeObject(pending);
            serialized = bytes.toByteArray();
        }
        OauthStateService.PendingOauth restored;
        try (ObjectInputStream input =
                new ObjectInputStream(new ByteArrayInputStream(serialized))) {
            restored = (OauthStateService.PendingOauth) input.readObject();
        }
        MockHttpSession session = new MockHttpSession();
        service.issue(session, OauthProvider.KAKAO);
        String attributeName = session.getAttributeNames().nextElement();
        session.setAttribute(attributeName, restored);

        service.validateAndConsume(session, OauthProvider.CHZZK, "state");

        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        session, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
    }

    @Test
    void rejectsMissingSession() {
        assertThatThrownBy(
                        () ->
                                service.validateAndConsume(
                                        null, OauthProvider.CHZZK, "state"))
                .isInstanceOf(InvalidOauthStateException.class);
    }
}
