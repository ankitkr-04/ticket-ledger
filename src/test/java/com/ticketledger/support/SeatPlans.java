package com.ticketledger.support;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Bodies for saving a seat plan. */
public final class SeatPlans {

    private SeatPlans() {}

    /** @param rows written as "F:12,13" with the row and the numbers of its seats, all of the only seat type */
    public static Map<String, Object> plan(long version, String seatTypeId, String... rows) {
        List<Map<String, Object>> all = new ArrayList<>();
        for (String text : rows) {
            String[] parts = text.split(":", -1);
            List<Map<String, Object>> seats = new ArrayList<>();
            for (String number : parts[1].split(",", -1)) {
                seats.add(seat(Integer.parseInt(number), Integer.parseInt(number), 0));
            }
            all.add(row(parts[0], all.size(), seats));
        }
        return Map.of("version", version, "seatTypes", List.of(Map.of("id", seatTypeId)), "rows", all);
    }

    public static Map<String, Object> row(String name, int y, List<Map<String, Object>> seats) {
        return Map.of("name", name, "y", y, "seats", seats);
    }

    public static Map<String, Object> seat(int number, int x, int type) {
        return Map.of("number", number, "x", x, "type", type);
    }
}
