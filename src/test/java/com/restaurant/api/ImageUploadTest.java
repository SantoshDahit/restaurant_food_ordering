package com.restaurant.api;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.http.HttpMethod;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

class ImageUploadTest extends IntegrationTestBase {
    private static final byte[] PNG = Arrays.copyOf(new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10}, 5000);

    private ResultActions upload(String email, byte[] data) throws Exception {
        var request = multipart("/v1/files/upload").file(new MockMultipartFile("file", "a.png", "image/png", data));
        if (email != null) request.header("Authorization", bearer(email));
        return mockMvc.perform(request);
    }

    @Test
    void uploadedImageIsServedPubliclyWithItsRealType() throws Exception {
        upload(null, PNG).andExpect(status().isUnauthorized());
        String url = json(upload(OWNER_A, PNG).andExpect(status().isOk())).path("url").asText();
        em.flush();
        em.clear();
        call(HttpMethod.GET, url.replaceFirst("^/api", ""), null, null).andExpect(status().isOk())
                .andExpect(content().contentType("image/png")).andExpect(content().bytes(PNG))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"));
    }

    @Test
    void nonImagesAndOversizedFilesAreRefused() throws Exception {
        upload(OWNER_A, "<html><script>alert(1)</script></html>".getBytes(StandardCharsets.UTF_8)).andExpect(status().isBadRequest());
        upload(OWNER_A, Arrays.copyOf(PNG, 2 * 1024 * 1024 + 1)).andExpect(status().isPayloadTooLarge());
    }

    @Test
    void healthIsPublic() throws Exception {
        call(HttpMethod.GET, "/v1/health", null, null).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("UP"));
    }
}
