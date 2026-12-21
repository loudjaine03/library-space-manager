package com.espacelib.client;

import EspaceIDL.BookingListenerPOA;
import java.util.function.Consumer;
import org.bson.Document;

/**
 * CORBA servant on the CLIENT side: the server calls it (callback) whenever a
 * slot is booked or freed, or a sensor reports a new occupancy. The event is forwarded to the open browser pages,
 * which refresh the slot grid immediately.
 */
public final class BookingListenerImpl extends BookingListenerPOA {

    private final Consumer<Document> sink;

    public BookingListenerImpl(Consumer<Document> sink) {
        this.sink = sink;
    }

    @Override
    public void onBookingChanged(String roomId, String date, int slot, String status) {
        sink.accept(new Document("type", "slotChanged").append("roomId", roomId)
            .append("date", date).append("slot", slot).append("status", status));
    }

    @Override
    public void onOccupancyChanged(String zoneId, int count, int capacity) {
        sink.accept(new Document("type", "occupancy").append("zoneId", zoneId)
            .append("count", count).append("capacity", capacity));
    }

    @Override
    public boolean ping() {
        return true;
    }
}
