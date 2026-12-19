package org.hvtra.orderservice.client;

import org.springframework.cloud.openfeign.FeignClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;

import java.util.List;

@FeignClient(name = "identity-service", contextId = "orderIdentityUserClient",
        url = "${clients.identity.url:${clients.identity-service.url:}}")
public interface IdentityUserClient {
    @PostMapping("/internal/identity/users/batch")
    List<UserBrief> findBySubjects(@RequestBody List<String> subjects);

    record UserBrief(String keycloakSubject, String fullName, String username, String email) {}
}
