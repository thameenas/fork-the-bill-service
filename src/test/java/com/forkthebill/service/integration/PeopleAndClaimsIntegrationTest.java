package com.forkthebill.service.integration;

import io.restassured.path.json.JsonPath;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.containsInAnyOrder;
import static org.hamcrest.Matchers.empty;
import static org.hamcrest.Matchers.equalTo;
import static org.hamcrest.Matchers.hasSize;

@DisplayName("Joining, claiming and finishing")
class PeopleAndClaimsIntegrationTest extends IntegrationTest {

    private String slug;
    private String pizza;
    private String asha;

    @BeforeEach
    void billWithAsha() {
        JsonPath bill = create(bill(List.of(item("Pizza", "300.00"), item("Cola", "100.00"))));
        slug = bill.getString("slug");
        pizza = bill.getString("items[0].id");
        asha = join(slug, "Asha");
    }

    @Test
    @DisplayName("A new person owes nothing and is not finished")
    void joining() {
        getBill(slug)
                .body("people", hasSize(1))
                .body("people[0].name", equalTo("Asha"))
                .body("people[0].itemsClaimed", empty())
                .body("people[0].subtotal", amount("0"))
                .body("people[0].totalOwed", amount("0"))
                .body("people[0].finished", equalTo(false));
    }

    @Test
    @DisplayName("Joining needs a name and an existing bill")
    void badJoin() {
        assertError(api().body(Map.of("name", " ")).post("/expense/{slug}/people", slug).then(), 400);
        assertError(api().body(Map.of("name", "Ravi")).post("/expense/no-such-bill/people").then(), 404);
    }

    @Test
    @DisplayName("Claiming links the item and the person by id, and unclaiming undoes it")
    void claimAndUnclaim() {
        claim(slug, pizza, asha).statusCode(200)
                .body("items[0].claimedBy", contains(asha))
                .body("people[0].itemsClaimed", contains(pizza))
                .body("people[0].totalOwed", amount("345"));
        getBill(slug).body("items[0].claimedBy", contains(asha));

        unclaim(slug, pizza, asha).statusCode(200)
                .body("items[0].claimedBy", empty())
                .body("people[0].itemsClaimed", empty())
                .body("people[0].totalOwed", amount("0"));
        getBill(slug).body("items[0].claimedBy", empty());
    }

    @Test
    @DisplayName("When a second person claims an item, the first person owes less")
    void sharing() {
        String ravi = join(slug, "Ravi");
        claim(slug, pizza, asha).body(person("Asha", "totalOwed"), amount("345"));

        claim(slug, pizza, ravi).statusCode(200)
                .body("items[0].claimedBy", containsInAnyOrder(asha, ravi))
                .body(person("Asha", "totalOwed"), amount("172.50"))
                .body(person("Ravi", "totalOwed"), amount("172.50"));

        unclaim(slug, pizza, ravi).statusCode(200)
                .body(person("Asha", "totalOwed"), amount("345"));
    }

    @Test
    @DisplayName("Claims that make no sense are refused")
    void badClaims() {
        assertError(unclaim(slug, pizza, asha), 400); // not claimed yet
        claim(slug, pizza, asha).statusCode(200);
        assertError(claim(slug, pizza, asha), 400); // already claimed

        assertError(claim(slug, UNKNOWN_ID, asha), 404);
        assertError(claim(slug, pizza, UNKNOWN_ID), 404);
        assertError(claim("no-such-bill", pizza, asha), 404);
        assertError(unclaim(slug, UNKNOWN_ID, asha), 404);
        assertError(unclaim(slug, pizza, UNKNOWN_ID), 404);

        Map<String, Object> nobody = new HashMap<>();
        nobody.put("personId", null);
        assertError(api().body(nobody).post("/expense/{slug}/items/{item}/claim", slug, pizza).then(), 400);
    }

    @Test
    @DisplayName("A person can be finished, then pending again")
    void finishing() {
        api().put("/expense/{slug}/people/{person}/finish", slug, asha).then().statusCode(200);
        getBill(slug).body("people[0].finished", equalTo(true));

        api().put("/expense/{slug}/people/{person}/pending", slug, asha).then().statusCode(200);
        getBill(slug).body("people[0].finished", equalTo(false));

        for (String state : List.of("finish", "pending")) {
            assertError(api().put("/expense/{slug}/people/{person}/{state}", slug, UNKNOWN_ID, state).then(), 404);
            assertError(api().put("/expense/no-such-bill/people/{person}/{state}", asha, state).then(), 404);
        }
    }
}
