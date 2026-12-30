package com.forkthebill.service.integration;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.equalTo;

@DisplayName("Uploading a photo of a bill")
class UploadIntegrationTest extends IntegrationTest {

    private static final byte[] PHOTO = {(byte) 0xFF, (byte) 0xD8, 1, 2, 3, (byte) 0xFF, (byte) 0xD9};

    private static final String GEMINI_BILL = """
            {
              "restaurantName": "Spice Garden", "date": "2026-01-01",
              "subtotal": "700.00", "tax": "70.00", "serviceCharge": "35.00", "totalAmount": "805.00",
              "items": [
                {"name": "Pizza", "price": "600.00", "quantity": "1"},
                {"name": "Cola", "price": "100.00", "quantity": "2"}
              ]
            }""";

    @Test
    @DisplayName("The photo is sent to Gemini and becomes a bill, one item per portion")
    void upload() {
        gemini.willReply(GEMINI_BILL);

        String slug = upload(PHOTO, "Priya").post("/expense/upload")
                .then().statusCode(201).extract().jsonPath().getString("slug");

        assertThat(gemini.lastPhoto()).isEqualTo(PHOTO);
        getBill(slug)
                .body("payerName", equalTo("Priya"))
                .body("restaurantName", equalTo("Spice Garden"))
                .body("subtotal", amount("700"))
                .body("tax", amount("70"))
                .body("serviceCharge", amount("35"))
                .body("totalAmount", amount("805"))
                .body("items.name", contains("Pizza", "Cola", "Cola"))
                .body("items.quantity", contains(1, 1, 1))
                .body("items.totalQuantity", contains(1, 2, 2))
                .body("items[0].price", amount("600"))
                .body("items[1].price", amount("50"))
                .body("items[2].price", amount("50"));
    }

    @Test
    @DisplayName("Gemini's answer may be wrapped in a code block or use plain numbers")
    void otherGeminiStyles() {
        String plainNumbers = GEMINI_BILL.replaceAll("\"(\\d+(\\.\\d+)?)\"", "$1");
        for (String reply : List.of("```json\n" + GEMINI_BILL + "\n```", plainNumbers)) {
            gemini.willReply(reply);

            upload(PHOTO, "Priya").post("/expense/upload")
                    .then().statusCode(201)
                    .body("totalAmount", amount("805"))
                    .body("items[1].price", amount("50"));
        }
    }

    @Test
    @DisplayName("A photo Gemini cannot read gives an error, not a broken bill")
    void unreadablePhoto() {
        gemini.willReply("Sorry, I cannot read this image.");

        assertError(upload(PHOTO, "Priya").post("/expense/upload").then(), 500);
    }
}
