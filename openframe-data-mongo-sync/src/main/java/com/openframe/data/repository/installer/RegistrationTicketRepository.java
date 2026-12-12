package com.openframe.data.repository.installer;

import com.openframe.data.document.installer.RegistrationTicket;
import org.springframework.data.mongodb.repository.MongoRepository;
import org.springframework.data.mongodb.repository.ReadPreference;
import org.springframework.stereotype.Repository;

import java.util.Optional;

@Repository
public interface RegistrationTicketRepository extends MongoRepository<RegistrationTicket, String>, CustomRegistrationTicketRepository {

    @ReadPreference("primary")
    Optional<RegistrationTicket> findByTicketHash(String ticketHash);
}
