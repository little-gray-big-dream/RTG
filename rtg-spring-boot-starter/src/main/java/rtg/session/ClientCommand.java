package rtg.session;

import com.fasterxml.jackson.databind.node.ObjectNode;
import rtg.room.Peer;

/** Register a Spring bean to handle a named business command on either transport. */
public interface ClientCommand {
    String op();
    void handle(Peer sender, ObjectNode request);
}
