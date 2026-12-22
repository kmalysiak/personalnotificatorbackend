package pl.kmalysiak.notificator.service;

import com.google.api.client.testing.http.MockHttpTransport;
import com.google.api.client.testing.http.MockLowLevelHttpRequest;
import com.google.api.client.testing.http.MockLowLevelHttpResponse;
import com.google.auth.oauth2.AccessToken;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.firebase.FirebaseApp;
import com.google.firebase.FirebaseOptions;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import pl.kmalysiak.notificator.model.NotificationData;
import pl.kmalysiak.notificator.service.ws.NotificationHandler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.Date;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;

/**
 * Prawdziwe SDK Firebase bez sieci. Z firebase-admin wykluczony jest google-cloud-storage (i z nim Jackson 2) -
 * brakująca klasa wyszłaby dopiero w działaniu, przy starcie, logowaniu albo wysyłce FCM.
 */
class FirebaseSdkTest {
    private static final NotificationData ND = new NotificationData("ws", "reconnect_request", "połącz", "1764500000");
    private final NotificationService service = new NotificationService(mock(NotificationHandler.class));

    @BeforeEach
    @AfterEach
    void deleteFirebaseApps() {
        FirebaseApp.getApps().forEach(FirebaseApp::delete);
    }

    private static MockLowLevelHttpRequest fcmResponds(int status, String body) {
        MockLowLevelHttpRequest request = new MockLowLevelHttpRequest()
                .setResponse(new MockLowLevelHttpResponse().setStatusCode(status).setContentType("application/json").setContent(body));
        FirebaseApp.initializeApp(FirebaseOptions.builder()
                .setCredentials(GoogleCredentials.create(new AccessToken("t", new Date(System.currentTimeMillis() + 3_600_000))))
                .setProjectId("test")
                .setHttpTransport(new MockHttpTransport.Builder().setLowLevelHttpRequest(request).build())
                .build());
        return request;
    }

    @Test
    void jackson2AndStorageStayOffClasspath() {
        assertThrows(ClassNotFoundException.class, () -> Class.forName("com.fasterxml.jackson.databind.ObjectMapper"));
        assertThrows(ClassNotFoundException.class, () -> Class.forName("com.google.cloud.storage.Storage"));
    }

    @Test
    void startsFromServiceAccountFileAndRejectsInvalidToken(@TempDir Path dir) throws Exception {
        KeyPairGenerator rsa = KeyPairGenerator.getInstance("RSA");
        rsa.initialize(2048);
        String key = Base64.getEncoder().encodeToString(rsa.generateKeyPair().getPrivate().getEncoded());
        Path file = dir.resolve("sa.json");
        Files.writeString(file, """
                {"type":"service_account","project_id":"test","private_key_id":"1","client_id":"1",
                 "client_email":"t@test.iam.gserviceaccount.com","token_uri":"https://oauth2.googleapis.com/token",
                 "private_key":"-----BEGIN PRIVATE KEY-----\\n%s\\n-----END PRIVATE KEY-----\\n"}""".formatted(key));

        TokenVerifierService verifier = new TokenVerifierService(file.toString());

        assertFalse(verifier.verifyAndGetUid("to.nie.jwt").isOk());
    }

    @Test
    void sendsFcmMessage() throws Exception {
        MockLowLevelHttpRequest request = fcmResponds(200, "{\"name\":\"projects/test/messages/1\"}");

        service.sendMessage("fcm-token", ND, "klucz", 60_000);

        String body = request.getContentAsString();
        assertTrue(body.contains("\"token\":\"fcm-token\""), body);
        assertTrue(body.contains("\"type\":\"reconnect_request\"") && body.contains("\"level\":\"info\""), body);
        assertTrue(body.contains("\"collapse_key\":\"klucz\""), body);
    }

    @Test
    void unregisteredTokenBecomesInvalidToken() {
        fcmResponds(404, """
                {"error":{"code":404,"status":"NOT_FOUND","message":"brak","details":[
                 {"@type":"type.googleapis.com/google.firebase.fcm.v1.FcmError","errorCode":"UNREGISTERED"}]}}""");

        FcmException e = assertThrows(FcmException.class, () -> service.sendMessage("fcm-token", ND, null, -1));
        assertEquals(FcmException.ErrorCode.INVALID_TOKEN, e.getErrorCode());
    }
}
