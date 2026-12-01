package com.campushub.modules.marketplace.service;

import com.campushub.common.enums.UserStatus;
import com.campushub.common.exception.AppException;
import com.campushub.common.exception.ErrorCode;
import com.campushub.modules.locker.entity.LockerStatus;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.marketplace.dto.SavedSearchRequest;
import com.campushub.modules.marketplace.dto.SavedSearchResponse;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.entity.SavedSearch;
import com.campushub.modules.marketplace.repository.CategoryRepository;
import com.campushub.modules.marketplace.repository.SavedSearchRepository;
import com.campushub.modules.notification.service.NotificationService;
import com.campushub.modules.user.repository.UserRepository;
import jakarta.validation.Valid;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.List;

@Service
@Validated
public class SavedSearchService {
    private final SavedSearchRepository savedSearchRepository;
    private final UserRepository userRepository;
    private final CategoryRepository categoryRepository;
    private final LockerRepository lockerRepository;
    private final NotificationService notificationService;

    public SavedSearchService(SavedSearchRepository savedSearchRepository, UserRepository userRepository,
                              CategoryRepository categoryRepository, LockerRepository lockerRepository,
                              NotificationService notificationService) {
        this.savedSearchRepository = savedSearchRepository;
        this.userRepository = userRepository;
        this.categoryRepository = categoryRepository;
        this.lockerRepository = lockerRepository;
        this.notificationService = notificationService;
    }

    @Transactional(readOnly = true)
    public List<SavedSearchResponse> getMine(String username) {
        return savedSearchRepository.findTop20ByUserUsernameOrderByCreatedAtDescIdDesc(username)
                .stream().map(SavedSearchResponse::from).toList();
    }

    @Transactional
    public SavedSearchResponse create(@Valid SavedSearchRequest request, String username) {
        // Serialize the count + insert on an existing row, including the user's first watch.
        var user = userRepository.findByUsernameWithLock(username)
                .orElseThrow(() -> new AppException(ErrorCode.USER_NOT_FOUND));
        if (savedSearchRepository.countByUserId(user.getId()) >= 20) {
            throw new AppException(ErrorCode.SAVED_SEARCH_LIMIT_REACHED);
        }
        if (request.categoryId() != null) {
            categoryRepository.findByIdAndIsActiveTrue(request.categoryId())
                    .orElseThrow(() -> new AppException(ErrorCode.CATEGORY_NOT_FOUND));
        }
        if (request.lockerId() != null) {
            var locker = lockerRepository.findById(request.lockerId())
                    .orElseThrow(() -> new AppException(ErrorCode.LOCKER_NOT_FOUND));
            if (locker.getStatus() != LockerStatus.ACTIVE) {
                throw new AppException(ErrorCode.LOCKER_NOT_ACTIVE);
            }
        }
        return SavedSearchResponse.from(savedSearchRepository.save(new SavedSearch(user, request)));
    }

    @Transactional
    public SavedSearchResponse setAlerts(Long id, boolean enabled, String username) {
        var saved = findOwned(id, username);
        saved.setAlertsEnabled(enabled);
        return SavedSearchResponse.from(saved);
    }

    @Transactional
    public void delete(Long id, String username) {
        savedSearchRepository.delete(findOwned(id, username));
    }

    private SavedSearch findOwned(Long id, String username) {
        return savedSearchRepository.findByIdAndUserUsername(id, username)
                .orElseThrow(() -> new AppException(ErrorCode.SAVED_SEARCH_NOT_FOUND));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void notifyNewListing(Product product) {
        if (product.getStatus() != ProductStatus.ACTIVE) return;
        long afterUserId = 0;
        while (true) {
            var recipients = savedSearchRepository.findMatchingRecipientIds(product.getId(),
                    ProductStatus.ACTIVE, UserStatus.ACTIVE, afterUserId, PageRequest.of(0, 100));
            if (recipients.isEmpty()) return;
            for (Long userId : recipients) {
                notificationService.createNotification(userRepository.getReferenceById(userId),
                        "New listing matches your saved search", product.getTitle(),
                        "SAVED_SEARCH_MATCH", "PRODUCT", product.getId());
            }
            afterUserId = recipients.get(recipients.size() - 1);
        }
    }
}
