package com.maple.rtg.session;

import com.fasterxml.jackson.databind.node.ObjectNode;

/** A business application can supply its own Spring bean for an existing identity provider. */
@FunctionalInterface
public interface PlayerAuthenticator {
    PlayerIdentity authenticate(ObjectNode credentials, String remoteIp);

    /** Optional platform lookup for a player who has never connected to this node. */
    default PlayerIdentity findById(long id) { return null; }
}
