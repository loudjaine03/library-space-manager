package com.espacelib.server;

import EspaceIDL.InvalidRequest;
import EspaceIDL.NotAuthorized;
import EspaceIDL.SensorServicePOA;
import com.espacelib.common.util.Validator.ValidationException;
import com.espacelib.server.Errors.NotAuthorizedError;

/**
 * CORBA servant used by the people-counting sensors of the free-access
 * spaces. Separate from BookingService: a sensor has no user account, it
 * authenticates each report with an HMAC signature instead.
 */
public final class SensorServiceImpl extends SensorServicePOA {

    private final OccupancyService occupancy;

    public SensorServiceImpl(OccupancyService occupancy) {
        this.occupancy = occupancy;
    }

    @Override
    public int reportOccupancy(String sensorId, String zoneId, int entries, int exits, long timestamp, String signature)
            throws NotAuthorized, InvalidRequest {
        try {
            return occupancy.report(sensorId, zoneId, entries, exits, timestamp, signature);
        } catch (NotAuthorizedError e) {
            throw new NotAuthorized(e.getMessage());
        } catch (ValidationException e) {
            throw new InvalidRequest(e.getMessage());
        }
    }
}
