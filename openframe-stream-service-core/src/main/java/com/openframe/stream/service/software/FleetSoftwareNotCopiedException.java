package com.openframe.stream.service.software;

import java.util.Collection;

public class FleetSoftwareNotCopiedException extends RuntimeException {

    public FleetSoftwareNotCopiedException(Collection<Long> softwareIds) {
        super("Fleet software or its title is not copied yet: " + softwareIds);
    }
}
