package com.campushub.modules.marketplace;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.marketplace.dto.SavedSearchRequest;
import com.campushub.modules.marketplace.repository.SavedSearchRepository;
import com.campushub.modules.marketplace.service.SavedSearchService;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest
@ActiveProfiles("test")
class SavedSearchConcurrencyIntegrationTest {
    @Autowired SavedSearchService service;
    @Autowired SavedSearchRepository savedSearchRepository;
    @Autowired UserRepository userRepository;

    @Test
    void concurrentCreatesSerializeOnTheUserAndCannotExceedTwenty() throws Exception {
        var owner = new User();
        String username = "watch-race-" + UUID.randomUUID().toString().substring(0, 8);
        owner.setUsername(username);
        owner.setEmail(username + "@test.com");
        owner.setFullName("Watch race");
        owner.setPasswordHash("hash");
        owner.setRole(Role.STUDENT);
        owner.setStatus(UserStatus.ACTIVE);
        owner = userRepository.saveAndFlush(owner);
        var request = new SavedSearchRequest("Book watch", "book", null, null, null, null, null, true);
        var executor = Executors.newFixedThreadPool(2);
        var ready = new CountDownLatch(2);
        var start = new CountDownLatch(1);
        try {
            for (int i = 0; i < 19; i++) service.create(request, username);
            var results = new ArrayList<Future<ErrorCode>>();
            for (int i = 0; i < 2; i++) {
                results.add(executor.submit(() -> {
                    ready.countDown();
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    try {
                        service.create(request, username);
                        return null;
                    } catch (AppException e) {
                        return e.getErrorCode();
                    }
                }));
            }
            assertTrue(ready.await(10, TimeUnit.SECONDS));
            start.countDown();
            int success = 0;
            int rejected = 0;
            for (var result : results) {
                ErrorCode code = result.get(15, TimeUnit.SECONDS);
                if (code == null) success++;
                else {
                    assertEquals(ErrorCode.SAVED_SEARCH_LIMIT_REACHED, code);
                    rejected++;
                }
            }
            assertEquals(1, success);
            assertEquals(1, rejected);
            assertEquals(20, savedSearchRepository.countByUserId(owner.getId()));
        } finally {
            start.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
            for (var saved : service.getMine(username)) service.delete(saved.id(), username);
            userRepository.deleteById(owner.getId());
        }
    }
}
