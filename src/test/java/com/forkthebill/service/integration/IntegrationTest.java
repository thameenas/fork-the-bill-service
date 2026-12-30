package com.forkthebill.service.integration;

import com.google.genai.Client;
import io.restassured.config.RestAssuredConfig;
import io.restassured.http.ContentType;
import io.restassured.path.json.JsonPath;
import io.restassured.path.json.config.JsonPathConfig.NumberReturnType;
import io.restassured.response.ValidatableResponse;
import io.restassured.specification.RequestSpecification;
import org.hamcrest.Description;
import org.hamcrest.Matcher;
import org.hamcrest.TypeSafeMatcher;
import org.junit.jupiter.api.Tag;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static io.restassured.RestAssured.given;
import static io.restassured.config.JsonConfig.jsonConfig;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.blankOrNullString;

/**
 * Starts the whole backend with a real PostgreSQL and a fake Gemini.
 *
 * <p>Tests talk to it only over HTTP and never use the app's own classes, so they
 * describe what any backend for this app must do, whatever language it is in.
 */
@Tag("integration")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        // Use the app's real settings, not the H2 ones the unit tests use
        properties = "spring.config.location=file:src/main/resources/application.properties")
abstract class IntegrationTest {

    static final String FRONTEND = "http://localhost:3000";
    static final String UNKNOWN_ID = "00000000-0000-0000-0000-000000000000";

    static final FakeGemini gemini = new FakeGemini();
    // Shared by all test classes; Testcontainers removes it when the run ends
    private static final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:15");

    static {
        postgres.start();
        Client.setDefaultBaseUrls(Optional.of(gemini.url()), Optional.empty());
    }

    @DynamicPropertySource
    static void settings(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", postgres::getJdbcUrl);
        registry.add("spring.datasource.username", postgres::getUsername);
        registry.add("spring.datasource.password", postgres::getPassword);
        registry.add("spring.jpa.show-sql", () -> false);
        registry.add("cors.allowed-origins", () -> FRONTEND);
    }

    // Without this, amounts are read as floats and 99.99 becomes 99.99000549...
    private static final RestAssuredConfig EXACT_AMOUNTS = RestAssuredConfig.config()
            .jsonConfig(jsonConfig().numberReturnType(NumberReturnType.BIG_DECIMAL));

    @LocalServerPort
    private int port;

    // --- calling the API ---

    RequestSpecification api() {
        return given().config(EXACT_AMOUNTS).port(port).contentType(ContentType.JSON);
    }

    RequestSpecification upload(byte[] photo, String payerName) {
        return given().config(EXACT_AMOUNTS).port(port)
                .multiPart("bill", "bill.jpg", photo, "image/jpeg")
                .multiPart("payerName", payerName);
    }

    /** Creates a bill and returns it. */
    JsonPath create(Map<String, Object> bill) {
        return api().body(bill).post("/expense").then().statusCode(201).extract().jsonPath();
    }

    ValidatableResponse getBill(String slug) {
        return api().get("/expense/{slug}", slug).then().statusCode(200);
    }

    ValidatableResponse update(String slug, Map<String, Object> bill) {
        return api().body(bill).put("/expense/{slug}", slug).then();
    }

    /** Adds a person and returns their id. */
    String join(String slug, String name) {
        return api().body(Map.of("name", name)).post("/expense/{slug}/people", slug)
                .then().statusCode(200)
                .extract().jsonPath().getString("people.find { it.name == '" + name + "' }.id");
    }

    ValidatableResponse claim(String slug, String itemId, String personId) {
        return api().body(Map.of("personId", personId))
                .post("/expense/{slug}/items/{item}/claim", slug, itemId).then();
    }

    ValidatableResponse unclaim(String slug, String itemId, String personId) {
        return api().delete("/expense/{slug}/items/{item}/claim/{person}", slug, itemId, personId).then();
    }

    // --- building requests ---

    /** A bill with 40 tax and 20 service charge. */
    static Map<String, Object> bill(List<Map<String, Object>> items) {
        return bill("40.00", "20.00", items);
    }

    static Map<String, Object> bill(String tax, String serviceCharge, List<Map<String, Object>> items) {
        BigDecimal subtotal = items.stream()
                .map(item -> (BigDecimal) item.get("price"))
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        Map<String, Object> bill = new HashMap<>();
        bill.put("payerName", "Priya");
        bill.put("restaurantName", "Spice Garden");
        bill.put("subtotal", subtotal);
        bill.put("tax", new BigDecimal(tax));
        bill.put("serviceCharge", new BigDecimal(serviceCharge));
        bill.put("totalAmount", subtotal.add(new BigDecimal(tax)).add(new BigDecimal(serviceCharge)));
        bill.put("items", items);
        return bill;
    }

    static Map<String, Object> item(String name, String price) {
        return Map.of("name", name, "price", new BigDecimal(price), "quantity", 1, "totalQuantity", 1);
    }

    static Map<String, Object> existingItem(String id, String name, String price) {
        Map<String, Object> item = new HashMap<>(item(name, price));
        item.put("id", id);
        return item;
    }

    // --- checking answers ---

    /** Errors all look the same, and the frontend shows {@code message}. */
    static void assertError(ValidatableResponse response, int status) {
        response.statusCode(status)
                .body("status", equalTo(status))
                .body("error", not(blankOrNullString()))
                .body("message", not(blankOrNullString()))
                .body("path", not(blankOrNullString()))
                .body("timestamp", not(blankOrNullString()));
    }

    /** Matches a JSON number, so an amount sent as text like "100.00" fails. */
    static Matcher<Number> amount(String expected) {
        return new TypeSafeMatcher<>(Number.class) {
            @Override
            protected boolean matchesSafely(Number actual) {
                return new BigDecimal(actual.toString()).compareTo(new BigDecimal(expected)) == 0;
            }

            @Override
            public void describeTo(Description description) {
                description.appendText("the number ").appendText(expected);
            }
        };
    }

    static String person(String name, String field) {
        return "people.find { it.name == '" + name + "' }." + field;
    }
}
