package com.assessment.platform.service;

import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.stereotype.Service;

@Service
public class SessionRevocationService {

    private final ObjectProvider<FindByIndexNameSessionRepository<? extends Session>> sessionRepositoryProvider;

    public SessionRevocationService(
            ObjectProvider<FindByIndexNameSessionRepository<? extends Session>> sessionRepositoryProvider) {
        this.sessionRepositoryProvider = sessionRepositoryProvider;
    }

    public int revokeAllSessionsForUser(String normalizedEmail) {
        FindByIndexNameSessionRepository<? extends Session> repository = sessionRepositoryProvider.getIfAvailable();
        if (repository == null || normalizedEmail == null || normalizedEmail.isBlank()) {
            return 0;
        }
        Map<String, ? extends Session> sessions = repository.findByPrincipalName(normalizedEmail);
        int count = 0;
        for (String sessionId : sessions.keySet()) {
            repository.deleteById(sessionId);
            count++;
        }
        return count;
    }
}
