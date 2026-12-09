package com.maple.rtg.session;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.maple.rtg.room.Peer;

/** Register a Spring bean to handle a named business command on either transport. */
public interface ClientCommand {
    String op();
    void handle(Peer sender, ObjectNode request);
}
