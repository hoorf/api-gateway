package org.hrf.demo;

import org.hrf.gateway.core.GatewayEngine;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.junit4.SpringRunner;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

@RunWith(SpringRunner.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
public class ApiGatewayIntegrationTests {

    @Autowired
    private Environment environment;

    @Autowired
    private GatewayEngine gatewayEngine;

    private TestRestTemplate restTemplate = new TestRestTemplate();
    private String baseUrl;

    @Before
    public void setUp() {
        baseUrl = "http://localhost:" + environment.getProperty("local.server.port");
    }

    @Test
    public void callsMappedApiWithUnifiedResponse() {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "/api")
                .queryParam("method", "org.hrf.user")
                .queryParam("params", "{\"id\":\"42\"}")
                .build().encode().toUri();
        ResponseEntity<String> response = restTemplate.getForEntity(uri, String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().contains("\"code\":\"200\""));
        assertTrue(response.getBody().contains("\"data\":\"id:42\""));
        assertTrue(response.getBody().contains("\"requestId\":"));
    }

    @Test
    public void bindsNumericParameters() {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "/api")
                .queryParam("method", "org.hrf.add")
                .queryParam("params", "{\"a\":3,\"b\":4}")
                .build().encode().toUri();
        ResponseEntity<String> response = restTemplate.getForEntity(uri, String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        assertTrue(response.getBody().contains("\"data\":7"));
    }

    @Test
    public void unknownApiReturns404UnifiedCode() {
        URI uri = UriComponentsBuilder.fromHttpUrl(baseUrl + "/api")
                .queryParam("method", "no.such.api")
                .build().encode().toUri();
        ResponseEntity<String> response = restTemplate.getForEntity(uri, String.class);
        assertEquals(HttpStatus.NOT_FOUND, response.getStatusCode());
        assertTrue(response.getBody().contains("\"code\":\"404\""));
        assertTrue(response.getBody().contains("API_NOT_FOUND"));
    }

    @Test
    public void adminEndpointRequiresTokenAndServesMetrics() {
        ResponseEntity<String> noToken = restTemplate.getForEntity(baseUrl + "/gateway-admin/api/overview", String.class);
        assertEquals(HttpStatus.UNAUTHORIZED, noToken.getStatusCode());

        HttpHeaders headers = new HttpHeaders();
        headers.set("X-Admin-Token", "demo-admin-token");
        ResponseEntity<String> overview = restTemplate.exchange(baseUrl + "/gateway-admin/api/overview",
                HttpMethod.GET, new HttpEntity<Void>(headers), String.class);
        assertEquals(HttpStatus.OK, overview.getStatusCode());
        assertTrue(overview.getBody().contains("\"totalRequests\""));

        ResponseEntity<String> page = restTemplate.getForEntity(baseUrl + "/gateway-admin/", String.class);
        assertEquals(HttpStatus.OK, page.getStatusCode());
        assertTrue(page.getBody().contains("API Gateway Monitor"));
        assertTrue(gatewayEngine.isInitialized());
    }
}
