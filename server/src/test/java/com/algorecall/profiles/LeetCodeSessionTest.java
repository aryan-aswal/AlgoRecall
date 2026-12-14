package com.algorecall.profiles;

import com.algorecall.exception.BadRequestException;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestTemplate;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.*;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class LeetCodeSessionTest {

    @Test
    void normalizeSession_keepsSessionAndCsrfFromACookieString() {
        assertThat(ProfileService.normalizeSession("Cookie: foo=1; csrftoken=abc123; LEETCODE_SESSION=eyJ.x.y; other=2"))
                .isEqualTo("LEETCODE_SESSION=eyJ.x.y; csrftoken=abc123");
        assertThat(ProfileService.normalizeSession("LEETCODE_SESSION=eyJ.x.y;")).isEqualTo("eyJ.x.y");
        assertThat(ProfileService.normalizeSession("eyJ.x.y")).isEqualTo("eyJ.x.y");
        assertThatThrownBy(() -> ProfileService.normalizeSession("csrftoken=abc"))
                .isInstanceOf(BadRequestException.class);
    }

    @Test
    void signedInRequests_sendCsrfHeaderAndReferer() {
        RestTemplate rt = new RestTemplate();
        MockRestServiceServer server = MockRestServiceServer.bindTo(rt).build();
        LeetCodeProfileClient client = new LeetCodeProfileClient(rt, new ObjectMapper());
        server.expect(requestTo("https://leetcode.com/graphql"))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header("Cookie", "LEETCODE_SESSION=eyJ.x.y; csrftoken=abc123"))
                .andExpect(header("x-csrftoken", "abc123"))
                .andExpect(header("Referer", "https://leetcode.com/"))
                .andRespond(withSuccess("{\"data\":{\"userStatus\":{\"isSignedIn\":true,\"username\":\"aryan\"}}}", MediaType.APPLICATION_JSON));

        assertThat(client.signedInUsername("LEETCODE_SESSION=eyJ.x.y; csrftoken=abc123")).isEqualTo("aryan");
        server.verify();
    }
}
