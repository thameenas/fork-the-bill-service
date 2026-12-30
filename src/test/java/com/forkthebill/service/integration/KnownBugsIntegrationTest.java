package com.forkthebill.service.integration;

import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.List;

import static org.hamcrest.Matchers.contains;

/** These describe the correct behaviour, so they fail until each bug is fixed. */
@Tag("known-bug")
@DisplayName("Known bugs")
class KnownBugsIntegrationTest extends IntegrationTest {

    @Test
    @DisplayName("An item left out of an edit is deleted")
    void deleteItem() {
        JsonPath created = create(bill(List.of(item("Pizza", "300.00"), item("Cola", "100.00"))));
        String slug = created.getString("slug");

        update(slug, bill(List.of(existingItem(created.getString("items[0].id"), "Pizza", "300.00"))))
                .statusCode(200);

        getBill(slug)
                .body("items.name", contains("Pizza"))
                .body("totalAmount", amount("360"));
    }

    @Test
    @DisplayName("A bill can have no tax")
    void zeroTax() {
        JsonPath created = create(bill(List.of(item("Pizza", "300.00"))));

        update(created.getString("slug"),
                bill("0.00", "20.00", List.of(existingItem(created.getString("items[0].id"), "Pizza", "300.00"))))
                .statusCode(200)
                .body("totalAmount", amount("320"));
    }

    @ParameterizedTest(name = "when Gemini says {0}")
    @ValueSource(strings = {"100.00", "100"})
    @DisplayName("Portions add up to the item price")
    void portions(String price) {
        gemini.willReply("""
                {"restaurantName": "Test Cafe", "subtotal": "100.00", "tax": "0.00", "serviceCharge": "0.00",
                 "totalAmount": "100.00", "items": [{"name": "Momos", "price": "%s", "quantity": "3"}]}
                """.formatted(price));

        upload(new byte[]{1, 2, 3}, "Priya").post("/expense/upload")
                .then().statusCode(201)
                .body("items.price.sum()", amount("100"));
    }

    @Test
    @DisplayName("Shares of one item add up to its price")
    void sharesOfOneItem() {
        JsonPath created = create(bill("1.00", "0.00", List.of(item("Pizza", "100.00"))));
        String slug = created.getString("slug");
        for (String name : List.of("Asha", "Ravi", "Meera")) {
            claim(slug, created.getString("items[0].id"), join(slug, name)).statusCode(200);
        }

        getBill(slug).body("people.subtotal.sum()", amount("100"));
    }
}
