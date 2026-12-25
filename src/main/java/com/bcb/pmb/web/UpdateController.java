package com.bcb.pmb.web;

import com.bcb.pmb.security.AuthInterceptor;
import com.bcb.pmb.update.UpdateService;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Version status and one-click updates. Checking happens on its own, so the UI only reads the
 * status; installing is admin only.
 */
@RestController
@RequestMapping("/api/update")
public class UpdateController {

    private final UpdateService updates;

    public UpdateController(UpdateService updates) {
        this.updates = updates;
    }

    @GetMapping("/status")
    public Map<String, Object> status() {
        return updates.status();
    }

    @PostMapping("/apply")
    public Map<String, Object> apply(HttpServletRequest req) {
        return updates.apply(AuthInterceptor.user(req).username());
    }
}
