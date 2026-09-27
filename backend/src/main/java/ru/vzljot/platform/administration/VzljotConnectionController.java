package ru.vzljot.platform.administration;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import ru.vzljot.platform.integration.VzljotSqlConnection;

@RestController
public class VzljotConnectionController {
    private final VzljotSqlConnection connection;
    public VzljotConnectionController(VzljotSqlConnection connection) { this.connection = connection; }

    @GetMapping("/api/v1/administration/vzljot-connection")
    @PreAuthorize("hasAuthority('integrations.manage')")
    public VzljotSqlConnection.Result probe() { return connection.probe(); }
}
