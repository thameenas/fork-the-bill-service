package com.forkthebill.service.integration;

import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;

@DisplayName("Creating, reading and editing bills")
class BillIntegrationTest extends IntegrationTest {

    private static final List<Map<String, Object>> PIZZA_AND_COLA =
            List.of(item("Pizza", "300.00"), item("Cola", "100.00"));

    @Test
    @DisplayName("A new bill is returned in full and can be read back")
    void createAndRead() {
        JsonPath created = create(bill(PIZZA_AND_COLA));

        getBill(created.getString("slug"))
                .body("id", equalTo(created.getString("id")))
                .body("slug", matchesPattern("[a-z]+-[a-z]+-[a-z]+(-\\d+)?"))
                .body("payerName", equalTo("Priya"))
                .body("restaurantName", equalTo("Spice Garden"))
                .body("subtotal", amount("400"))
                .body("tax", amount("40"))
                .body("serviceCharge", amount("20"))
                .body("discount", nullValue())
                .body("totalAmount", amount("460"))
                .body("items.name", contains("Pizza", "Cola"))
                .body("items[0].price", amount("300"))
                .body("items[0].quantity", equalTo(1))
                .body("items[0].totalQuantity", equalTo(1))
                .body("items[0].claimedBy", empty())
                .body("people", empty());
        assertThat(LocalDateTime.parse(created.getString("createdAt"))).isNotNull();
    }

    @Test
    @DisplayName("The answer has exactly the fields the frontend expects")
    void fieldNames() {
        String slug = create(bill(PIZZA_AND_COLA)).getString("slug");
        join(slug, "Asha");

        JsonPath bill = getBill(slug).extract().jsonPath();

        assertThat(bill.<String, Object>getMap("$")).containsOnlyKeys(
                "id", "slug", "restaurantName", "createdAt", "payerName", "totalAmount",
                "subtotal", "tax", "serviceCharge", "discount", "items", "people");
        assertThat(bill.<String, Object>getMap("items[0]")).containsOnlyKeys(
                "id", "name", "price", "quantity", "totalQuantity", "claimedBy");
        // "finished", not "isFinished"
        assertThat(bill.<String, Object>getMap("people[0]")).containsOnlyKeys(
                "id", "name", "itemsClaimed", "subtotal", "taxShare", "serviceChargeShare",
                "discountShare", "totalOwed", "finished");
    }

    @Test
    @DisplayName("A bill can start with people on it")
    void createWithPeople() {
        Map<String, Object> bill = bill(PIZZA_AND_COLA);
        bill.put("people", List.of(Map.of("name", "Asha"), Map.of("name", "Ravi")));

        getBill(create(bill).getString("slug"))
                .body("people", hasSize(2))
                .body(person("Asha", "totalOwed"), amount("0"))
                .body(person("Asha", "finished"), equalTo(false));
    }

    @ParameterizedTest(name = "without {0}")
    @ValueSource(strings = {"payerName", "totalAmount", "subtotal", "tax", "items"})
    @DisplayName("A bill with something missing is refused")
    void missingField(String field) {
        Map<String, Object> bill = bill(PIZZA_AND_COLA);
        bill.put(field, field.equals("items") ? List.of() : null);

        assertError(api().body(bill).post("/expense").then(), 400);
    }

    @Test
    @DisplayName("Items need a name and a positive price")
    void badItems() {
        for (Map<String, Object> bad : List.of(item("", "10"), item("Pizza", "-5"))) {
            assertError(api().body(bill(List.of(bad))).post("/expense").then(), 400);
        }
    }

    @Test
    @DisplayName("An unknown bill is not found")
    void unknownBill() {
        assertError(api().get("/expense/no-such-bill").then(), 404);
        assertError(update("no-such-bill", bill(PIZZA_AND_COLA)), 404);
    }

    @Test
    @DisplayName("Editing updates items by id, adds new ones and keeps claims")
    void edit() {
        JsonPath created = create(bill(PIZZA_AND_COLA));
        String slug = created.getString("slug");
        String pizza = created.getString("items[0].id");
        String cola = created.getString("items[1].id");
        String asha = join(slug, "Asha");
        claim(slug, pizza, asha).statusCode(200);

        Map<String, Object> edited = bill("50.00", "0.00", List.of(
                existingItem(pizza, "Large Pizza", "400.00"),
                existingItem(cola, "Cola", "50.00"),
                item("Coffee", "50.00")));
        edited.put("payerName", "Meera");
        edited.put("discount", new BigDecimal("25.00"));
        update(slug, edited).statusCode(200);

        getBill(slug)
                .body("payerName", equalTo("Meera"))
                .body("items.name", contains("Large Pizza", "Cola", "Coffee"))
                .body("items[0].id", equalTo(pizza))
                .body("items[0].claimedBy", contains(asha))
                .body("subtotal", amount("500"))
                .body("discount", amount("25"))
                .body("totalAmount", amount("525"))
                .body(person("Asha", "totalOwed"), amount("420")); // 400 + 40 tax - 20 discount
    }

    @Test
    @DisplayName("Totals come from the items, not from what was sent")
    void totalsAreRecalculated() {
        JsonPath created = create(bill(PIZZA_AND_COLA));
        Map<String, Object> edited = bill(List.of(
                existingItem(created.getString("items[0].id"), "Pizza", "300.00"),
                existingItem(created.getString("items[1].id"), "Cola", "100.00")));
        edited.put("subtotal", 1);
        edited.put("totalAmount", 1);

        update(created.getString("slug"), edited)
                .statusCode(200)
                .body("subtotal", amount("400"))
                .body("totalAmount", amount("460"));
    }

    @Test
    @DisplayName("A bad edit is refused and changes nothing")
    void badEdit() {
        String slug = create(bill(PIZZA_AND_COLA)).getString("slug");
        Map<String, Object> bad = new HashMap<>(bill(PIZZA_AND_COLA));
        bad.put("payerName", "");

        assertError(update(slug, bad), 400);
        getBill(slug).body("payerName", equalTo("Priya")).body("items", hasSize(2));
    }

    @Test
    @DisplayName("The frontend's website is allowed to call the API")
    void cors() {
        for (String method : List.of("GET", "POST", "PUT", "DELETE")) {
            api().header("Origin", FRONTEND)
                    .header("Access-Control-Request-Method", method)
                    .header("Access-Control-Request-Headers", "content-type")
                    .options("/expense/any-bill")
                    .then().statusCode(200)
                    .header("Access-Control-Allow-Origin", equalTo(FRONTEND));
        }
        api().header("Origin", "http://somewhere-else.example")
                .header("Access-Control-Request-Method", "GET")
                .options("/expense/any-bill")
                .then().header("Access-Control-Allow-Origin", nullValue());
    }
}
