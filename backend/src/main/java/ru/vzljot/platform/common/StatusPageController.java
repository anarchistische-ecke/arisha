package ru.vzljot.platform.common;

import org.springframework.stereotype.Controller;
import org.springframework.web.bind.annotation.GetMapping;

/** Static public status shell; production history is served independently by Caddy. */
@Controller
class StatusPageController {
    @GetMapping({"/status", "/status/"})
    String status() {
        return "redirect:/status/index.html";
    }
}
