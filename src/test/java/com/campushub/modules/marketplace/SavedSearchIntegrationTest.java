package com.campushub.modules.marketplace;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.entity.LockerStatus;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.marketplace.dto.*;
import com.campushub.modules.marketplace.entity.*;
import com.campushub.modules.marketplace.repository.*;
import com.campushub.modules.marketplace.service.MarketplaceService;
import com.campushub.modules.marketplace.service.SavedSearchService;
import com.campushub.modules.notification.entity.Notification;
import com.campushub.modules.notification.repository.NotificationRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.transaction.TestTransaction;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class SavedSearchIntegrationTest {
    private static final String API = "/api/v1/saved-searches";
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired SavedSearchService savedSearchService;
    @Autowired MarketplaceService marketplaceService;
    @Autowired SavedSearchRepository savedSearchRepository;
    @Autowired ProductRepository productRepository;
    @Autowired UserRepository userRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired LockerRepository lockerRepository;
    @Autowired NotificationRepository notificationRepository;
    @Autowired JdbcTemplate jdbcTemplate;

    private User watcher;
    private User seller;
    private Category category;
    private Category otherCategory;
    private Locker locker;
    private Locker otherLocker;

    @BeforeEach
    void setup() {
        watcher = createUser("saved-watcher");
        seller = createUser("saved-seller");
        category = createCategory("saved-books");
        otherCategory = createCategory("saved-other");
        locker = createLocker("saved-locker");
        otherLocker = createLocker("saved-other-locker");
    }

    private User createUser(String username) {
        var result = new User();
        result.setUsername(username);
        result.setEmail(username + "@test.com");
        result.setPasswordHash("hash");
        result.setFullName(username);
        result.setRole(Role.STUDENT);
        result.setStatus(UserStatus.ACTIVE);
        result.setIdentityVerified(true);
        result.setIdentityReviewedAt(LocalDateTime.now());
        return userRepository.save(result);
    }

    private Category createCategory(String name) {
        var result = new Category();
        result.setName(name);
        result.setSlug(name);
        result.setActive(true);
        return categoryRepository.save(result);
    }

    private Locker createLocker(String code) {
        var result = new Locker();
        result.setCode(code);
        result.setName(code);
        result.setLocation("Campus");
        result.setStatus(LockerStatus.ACTIVE);
        return lockerRepository.save(result);
    }

    private SavedSearchRequest watch(String search, boolean enabled) {
        return new SavedSearchRequest("My watch", search, null, null, null, null, null, enabled);
    }

    private ProductCreateRequest productRequest() {
        var request = new ProductCreateRequest();
        request.setTitle("Calculus TEXTbook");
        request.setDescription("Blue hardback, chapter_1 with exercises");
        request.setCategoryId(category.getId());
        request.setPrice(new BigDecimal("100.00"));
        request.setListingType(ListingType.BOTH);
        request.setLockerId(locker.getId());
        return request;
    }

    private List<Notification> alerts(User recipient) {
        return notificationRepository.findByUserIdOrderByCreatedAtDesc(recipient.getId(), PageRequest.of(0, 200))
                .getContent().stream().filter(n -> "SAVED_SEARCH_MATCH".equals(n.getType())).toList();
    }

    @Test
    void anonymousCannotAccessAnySavedSearchEndpoint() throws Exception {
        mvc.perform(get(API)).andExpect(status().isUnauthorized());
        mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(watch("book", true))))
                .andExpect(status().isUnauthorized());
        mvc.perform(patch(API + "/1/alerts").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"alertsEnabled\":false}"))
                .andExpect(status().isUnauthorized());
        mvc.perform(delete(API + "/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void createEchoesCanonicalFiltersAndListsOnlyCurrentUserNewestFirst() throws Exception {
        savedSearchService.create(watch("other", true), seller.getUsername());
        var first = savedSearchService.create(watch("first", false), watcher.getUsername());
        var body = mapper.createObjectNode().put("name", "  My\t Book  watch \n")
                .put("search", "  BLUE\n hardback  ").put("categoryId", category.getId())
                .put("minPrice", 0).put("maxPrice", 100).put("listingType", "BOTH")
                .put("lockerId", locker.getId()).put("alertsEnabled", true)
                .put("userId", seller.getId()).put("username", seller.getUsername());
        var response = mvc.perform(post(API).with(user(watcher.getUsername()))
                        .contentType(MediaType.APPLICATION_JSON).content(mapper.writeValueAsString(body)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("My Book watch"))
                .andExpect(jsonPath("$.search").value("BLUE\n hardback"))
                .andExpect(jsonPath("$.categoryId").value(category.getId()))
                .andExpect(jsonPath("$.minPrice").value(0))
                .andExpect(jsonPath("$.maxPrice").value(100))
                .andExpect(jsonPath("$.listingType").value("BOTH"))
                .andExpect(jsonPath("$.lockerId").value(locker.getId()))
                .andExpect(jsonPath("$.alertsEnabled").value(true))
                .andExpect(jsonPath("$.createdAt").exists())
                .andExpect(jsonPath("$.userId").doesNotExist()).andReturn();
        long newest = mapper.readTree(response.getResponse().getContentAsString()).get("id").asLong();
        mvc.perform(get(API).with(user(watcher.getUsername())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].id").value(newest))
                .andExpect(jsonPath("$[1].id").value(first.id()));
    }

    @Test
    void ownershipIsPrivateForToggleAndDeleteAndOwnerCanRemove() throws Exception {
        var saved = savedSearchService.create(watch("book", true), watcher.getUsername());
        for (long id : new long[]{saved.id(), Long.MAX_VALUE}) {
            mvc.perform(patch(API + "/" + id + "/alerts").with(user(seller.getUsername()))
                            .contentType(MediaType.APPLICATION_JSON).content("{\"alertsEnabled\":false}"))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("SAVED_SEARCH_NOT_FOUND"));
            mvc.perform(delete(API + "/" + id).with(user(seller.getUsername())))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("SAVED_SEARCH_NOT_FOUND"));
        }
        mvc.perform(patch(API + "/" + saved.id() + "/alerts").with(user(watcher.getUsername()))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"alertsEnabled\":false}"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.alertsEnabled").value(false))
                .andExpect(jsonPath("$.search").value("book"));
        mvc.perform(get(API).with(user(watcher.getUsername())))
                .andExpect(jsonPath("$[0].alertsEnabled").value(false));
        mvc.perform(delete(API + "/" + saved.id()).with(user(watcher.getUsername())))
                .andExpect(status().isNoContent()).andExpect(content().string(""));
        assertFalse(savedSearchRepository.existsById(saved.id()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"missingName", "blankName", "longName", "longSearch", "noFilters", "blankSearch",
            "wildcardsOnly", "negativeCategory", "zeroLocker", "negativeMin", "negativeMax", "largeMin",
            "largeMax", "preciseMin", "preciseMax", "reversedRange", "invalidType", "missingEnabled", "nullEnabled"})
    void rejectsInvalidCreatePayload(String invalid) throws Exception {
        ObjectNode body = mapper.createObjectNode().put("name", "Watch").put("search", "book").put("alertsEnabled", true);
        switch (invalid) {
            case "missingName" -> body.remove("name");
            case "blankName" -> body.put("name", " \t\n\u2003 ");
            case "longName" -> body.put("name", "x".repeat(81));
            case "longSearch" -> body.put("search", "x".repeat(201));
            case "noFilters" -> body.remove("search");
            case "blankSearch" -> body.put("search", " \t ");
            case "wildcardsOnly" -> body.put("search", "%_%");
            case "negativeCategory" -> body.put("categoryId", -1);
            case "zeroLocker" -> body.put("lockerId", 0);
            case "negativeMin" -> body.put("minPrice", -1);
            case "negativeMax" -> body.put("maxPrice", -1);
            case "largeMin" -> body.put("minPrice", new BigDecimal("10000000000.00"));
            case "largeMax" -> body.put("maxPrice", new BigDecimal("10000000000.00"));
            case "preciseMin" -> body.put("minPrice", new BigDecimal("0.001"));
            case "preciseMax" -> body.put("maxPrice", new BigDecimal("0.001"));
            case "reversedRange" -> body.put("minPrice", 101).put("maxPrice", 100);
            case "invalidType" -> body.put("listingType", "ALL");
            case "missingEnabled" -> body.remove("alertsEnabled");
            case "nullEnabled" -> body.putNull("alertsEnabled");
        }
        mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body)))
                .andExpect(status().isBadRequest());
        assertEquals(0, savedSearchRepository.countByUserId(watcher.getId()));
    }

    @Test
    void acceptsBoundaryLengthsPricesAndNullOptionalFilters() throws Exception {
        var request = new SavedSearchRequest("n".repeat(80), "s".repeat(200), null,
                BigDecimal.ZERO, new BigDecimal("9999999999.99"), null, null, false);
        mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(request)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.alertsEnabled").value(false));
        var categoryOnly = new SavedSearchRequest("Category", " \t ", category.getId(), null, null, null, null, true);
        mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(categoryOnly)))
                .andExpect(status().isCreated()).andExpect(jsonPath("$.search").isEmpty());
    }

    @Test
    void validatesReferencesAndToggleBody() throws Exception {
        var body = mapper.createObjectNode().put("name", "Watch").put("alertsEnabled", true);
        for (long id : new long[]{Long.MAX_VALUE, otherCategory.getId()}) {
            otherCategory.setActive(false);
            mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsString(body.deepCopy().put("categoryId", id))))
                    .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("CATEGORY_NOT_FOUND"));
        }
        mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body.deepCopy().put("lockerId", Long.MAX_VALUE))))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("LOCKER_NOT_FOUND"));
        otherLocker.setStatus(LockerStatus.INACTIVE);
        mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(body.deepCopy().put("lockerId", otherLocker.getId()))))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("LOCKER_NOT_ACTIVE"));
        var saved = savedSearchService.create(watch("book", true), watcher.getUsername());
        for (String invalid : List.of("{}", "{\"alertsEnabled\":null}")) {
            mvc.perform(patch(API + "/" + saved.id() + "/alerts").with(user(watcher.getUsername()))
                            .contentType(MediaType.APPLICATION_JSON).content(invalid))
                    .andExpect(status().isBadRequest());
        }
        assertTrue(savedSearchRepository.findById(saved.id()).orElseThrow().isAlertsEnabled());
    }

    @Test
    void limitsEachUserToTwentyAndDeleteFreesCapacity() throws Exception {
        for (int i = 0; i < 20; i++) savedSearchService.create(watch("book", true), watcher.getUsername());
        mvc.perform(post(API).with(user(watcher.getUsername())).contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsString(watch("book", true))))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("SAVED_SEARCH_LIMIT_REACHED"));
        mvc.perform(get(API).with(user(watcher.getUsername())))
                .andExpect(jsonPath("$.length()").value(20));
        long id = savedSearchService.getMine(watcher.getUsername()).get(0).id();
        savedSearchService.delete(id, watcher.getUsername());
        savedSearchService.create(watch("replacement", true), watcher.getUsername());
        savedSearchService.create(watch("independent", true), seller.getUsername());
        assertEquals(20, savedSearchRepository.countByUserId(watcher.getId()));
        assertEquals(1, savedSearchRepository.countByUserId(seller.getId()));
    }

    @ParameterizedTest
    @ValueSource(strings = {"title", "description", "wildcardPercent", "wildcardUnderscore", "searchMiss",
            "category", "categoryMiss", "minEqual", "minMiss", "maxEqual", "maxMiss", "both", "saleMiss",
            "rentalMiss", "locker", "lockerMiss", "allFilters", "nullDescription", "nullLocker", "nullLockerMiss", "internalSpaces"})
    void alertsUseExactlyTheMarketplaceFilterSemantics(String scenario) {
        String search = null;
        Long categoryId = null;
        BigDecimal min = null;
        BigDecimal max = null;
        ListingType type = null;
        Long lockerId = null;
        boolean expected = true;
        var productRequest = productRequest();
        switch (scenario) {
            case "title" -> search = "textBOOK";
            case "description" -> search = "BLUE HARDBACK";
            case "wildcardPercent" -> search = "cal%book";
            case "wildcardUnderscore" -> search = "chapt_r_1";
            case "searchMiss" -> { search = "chemistry"; expected = false; }
            case "category" -> categoryId = category.getId();
            case "categoryMiss" -> { categoryId = otherCategory.getId(); expected = false; }
            case "minEqual" -> min = new BigDecimal("100.00");
            case "minMiss" -> { min = new BigDecimal("100.01"); expected = false; }
            case "maxEqual" -> max = new BigDecimal("100.00");
            case "maxMiss" -> { max = new BigDecimal("99.99"); expected = false; }
            case "both" -> type = ListingType.BOTH;
            case "saleMiss" -> { type = ListingType.SALE; expected = false; }
            case "rentalMiss" -> { type = ListingType.RENT; expected = false; }
            case "locker" -> lockerId = locker.getId();
            case "lockerMiss" -> { lockerId = otherLocker.getId(); expected = false; }
            case "nullDescription" -> { search = "blue"; productRequest.setDescription(null); expected = false; }
            case "nullLocker" -> { search = "textbook"; productRequest.setLockerId(null); }
            case "nullLockerMiss" -> { lockerId = locker.getId(); productRequest.setLockerId(null); expected = false; }
            case "internalSpaces" -> { search = "calculus  textbook"; productRequest.setTitle("Calculus  TEXTbook"); }
            case "allFilters" -> {
                search = "book";
                categoryId = category.getId();
                min = new BigDecimal("100");
                max = new BigDecimal("100");
                type = ListingType.BOTH;
                lockerId = locker.getId();
            }
        }
        var request = new SavedSearchRequest("Watch", search, categoryId, min, max, type, lockerId, true);
        var savedSearch = savedSearchService.create(request, watcher.getUsername());
        assertEquals(1, jdbcTemplate.update("UPDATE saved_searches SET created_at = ? WHERE id = ?",
                Timestamp.valueOf(LocalDateTime.of(2000, 1, 1, 0, 0)), savedSearch.id()));
        var product = marketplaceService.createProduct(productRequest, seller.getUsername());
        var publicMatches = marketplaceService.getPublicProducts(categoryId, search, min, max, type, lockerId, PageRequest.of(0, 50));
        assertEquals(expected, publicMatches.stream().anyMatch(p -> p.getId().equals(product.getId())));
        assertEquals(expected ? 1 : 0, alerts(watcher).size());
        if (expected) {
            var alert = alerts(watcher).get(0);
            assertEquals("PRODUCT", alert.getReferenceType());
            assertEquals(product.getId(), alert.getReferenceId());
            assertFalse(alert.isRead());
        }
    }

    @Test
    void deduplicatesOverlappingWatchesAndExcludesOwnerDisabledLockedAndPendingUsers() {
        savedSearchService.create(watch("book", true), watcher.getUsername());
        savedSearchService.create(watch("calculus", true), watcher.getUsername());
        savedSearchService.create(watch("book", true), watcher.getUsername());
        savedSearchService.create(watch("book", true), seller.getUsername());
        var disabled = createUser("saved-disabled");
        var locked = createUser("saved-locked");
        var pending = createUser("saved-pending");
        savedSearchService.create(watch("book", false), disabled.getUsername());
        savedSearchService.create(watch("book", true), locked.getUsername());
        savedSearchService.create(watch("book", true), pending.getUsername());
        locked.setStatus(UserStatus.LOCKED);
        pending.setStatus(UserStatus.PENDING);
        marketplaceService.createProduct(productRequest(), seller.getUsername());
        assertEquals(1, alerts(watcher).size());
        for (User excluded : List.of(seller, disabled, locked, pending)) assertTrue(alerts(excluded).isEmpty());
    }

    @Test
    void enablingAndDeletingOnlyAffectsFutureCreatesAndUpdatesNeverAlert() {
        var old = marketplaceService.createProduct(productRequest(), seller.getUsername());
        var saved = savedSearchService.create(watch("book", false), watcher.getUsername());
        marketplaceService.createProduct(productRequest(), seller.getUsername());
        savedSearchService.setAlerts(saved.id(), true, watcher.getUsername());
        assertTrue(alerts(watcher).isEmpty());
        savedSearchService.notifyNewListing(productRepository.findById(old.getId()).orElseThrow());
        assertTrue(alerts(watcher).isEmpty(), "Old products cannot match a later watch");
        var fresh = marketplaceService.createProduct(productRequest(), seller.getUsername());
        assertEquals(1, alerts(watcher).size());
        var update = new ProductUpdateRequest();
        update.setTitle("Updated textbook");
        update.setPrice(new BigDecimal("90"));
        update.setCategoryId(category.getId());
        update.setVersion(fresh.getVersion());
        var updated = marketplaceService.updateProduct(fresh.getId(), update, seller.getUsername());
        var status = new ProductStatusUpdateRequest();
        status.setStatus(ProductStatus.HIDDEN);
        status.setVersion(updated.getVersion());
        var hidden = marketplaceService.updateProductStatus(fresh.getId(), status, seller.getUsername());
        status.setStatus(ProductStatus.ACTIVE);
        status.setVersion(hidden.getVersion());
        marketplaceService.updateProductStatus(fresh.getId(), status, seller.getUsername());
        assertEquals(1, alerts(watcher).size(), "Updates/republication must not notify");
        savedSearchService.delete(saved.id(), watcher.getUsername());
        marketplaceService.createProduct(productRequest(), seller.getUsername());
        assertEquals(1, alerts(watcher).size());
    }

    @Test
    void nonActiveListingsDoNotNotify() {
        savedSearchService.create(watch("book", true), watcher.getUsername());
        var product = new Product();
        product.setTitle("Hidden textbook");
        product.setCategory(category);
        product.setOwner(seller);
        product.setPrice(BigDecimal.TEN);
        product.setStatus(ProductStatus.HIDDEN);
        productRepository.save(product);
        savedSearchService.notifyNewListing(product);
        assertTrue(alerts(watcher).isEmpty());
    }

    @Test
    void recipientsAreBatchedWithoutMissingOrDuplicatingUsers() {
        for (int i = 0; i < 105; i++) {
            var recipient = createUser("saved-batch-" + i);
            savedSearchService.create(watch("book", true), recipient.getUsername());
            savedSearchService.create(watch("calculus", true), recipient.getUsername());
        }
        var product = marketplaceService.createProduct(productRequest(), seller.getUsername());
        for (int i = 0; i < 105; i++) {
            var notifications = alerts(userRepository.findByUsername("saved-batch-" + i).orElseThrow());
            assertEquals(1, notifications.size());
            assertEquals(product.getId(), notifications.get(0).getReferenceId());
        }
    }

    @Test
    void productAndAlertsRollbackInTheSameTransaction() {
        savedSearchService.create(watch("book", true), watcher.getUsername());
        var product = marketplaceService.createProduct(productRequest(), seller.getUsername());
        Long alertId = alerts(watcher).get(0).getId();
        TestTransaction.flagForRollback();
        TestTransaction.end();
        assertFalse(productRepository.existsById(product.getId()));
        assertFalse(notificationRepository.existsById(alertId));
    }
}
