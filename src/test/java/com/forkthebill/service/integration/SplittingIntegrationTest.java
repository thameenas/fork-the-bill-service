package com.forkthebill.service.integration;

import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

@DisplayName("Splitting the money")
class SplittingIntegrationTest extends IntegrationTest {

    @Test
    @DisplayName("Tax, service charge and discount are split by how much each person had")
    void shares() {
        JsonPath created = create(bill(List.of(item("Pizza", "300.00"), item("Cola", "100.00"))));
        String slug = created.getString("slug");
        String pizza = created.getString("items[0].id");
        String cola = created.getString("items[1].id");
        claim(slug, pizza, join(slug, "Asha")).statusCode(200);
        claim(slug, cola, join(slug, "Ravi")).statusCode(200);

        Map<String, Object> withDiscount = bill(List.of(
                existingItem(pizza, "Pizza", "300.00"), existingItem(cola, "Cola", "100.00")));
        withDiscount.put("discount", new BigDecimal("80.00"));
        update(slug, withDiscount).statusCode(200);

        getBill(slug)
                .body("totalAmount", amount("380"))
                .body(person("Asha", "subtotal"), amount("300"))
                .body(person("Asha", "taxShare"), amount("30"))
                .body(person("Asha", "serviceChargeShare"), amount("15"))
                .body(person("Asha", "discountShare"), amount("60"))
                .body(person("Asha", "totalOwed"), amount("285"))
                .body(person("Ravi", "subtotal"), amount("100"))
                .body(person("Ravi", "taxShare"), amount("10"))
                .body(person("Ravi", "serviceChargeShare"), amount("5"))
                .body(person("Ravi", "discountShare"), amount("20"))
                .body(person("Ravi", "totalOwed"), amount("95"));
    }

    @Test
    @DisplayName("Shares are rounded to the nearest paisa")
    void rounding() {
        // One third of 10.00 tax is 3.333..., two thirds is 6.666...
        JsonPath created = create(bill("10.00", "0.00", List.of(item("Tea", "10.00"), item("Cake", "20.00"))));
        String slug = created.getString("slug");
        claim(slug, created.getString("items[0].id"), join(slug, "Asha")).statusCode(200);
        claim(slug, created.getString("items[1].id"), join(slug, "Ravi")).statusCode(200)
                .body(person("Asha", "taxShare"), amount("3.33"))
                .body(person("Asha", "totalOwed"), amount("13.33"))
                .body(person("Ravi", "taxShare"), amount("6.67"))
                .body(person("Ravi", "totalOwed"), amount("26.67"));
    }
}
