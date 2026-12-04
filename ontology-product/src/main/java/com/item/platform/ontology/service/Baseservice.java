package com.item.platform.ontology.service;

import java.util.List;
import java.util.Set;

public class Baseservice {
    public static final String DEFAULT_DOMAIN = "ManufacturingMaintenance";
    public boolean hasRoleAccess(List<String> allowedRoles, String actorRole) {
        if (allowedRoles == null || allowedRoles.isEmpty() || allowedRoles.contains("*")) {
            return true;
        }
        return actorRole != null && allowedRoles.contains(actorRole);
    }
}
