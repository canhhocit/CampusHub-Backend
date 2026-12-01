package com.campushub.modules.marketplace;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.marketplace.entity.Category;
import com.campushub.modules.marketplace.entity.ListingType;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.CategoryRepository;
import com.campushub.modules.marketplace.repository.ProductRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class RelatedProductsIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CategoryRepository categoryRepository;
    @Autowired private ProductRepository productRepository;
    @Autowired private UserRepository userRepository;
    @Autowired private LockerRepository lockerRepository;

    private Category category;
    private User activeOwner;
    private User lockedOwner;
    private Locker primaryLocker;
    private Locker otherLocker;

    @BeforeEach
    void setUp() {
        category = new Category();
        category.setName("Related Category");
        category.setSlug("related-category");
        category.setActive(true);
        category = categoryRepository.save(category);

        activeOwner = owner("related-active", UserStatus.ACTIVE);
        lockedOwner = owner("related-locked", UserStatus.LOCKED);
        primaryLocker = locker("related-primary");
        otherLocker = locker("related-other");
    }

    @Test
    void returnsOnlyPublicProductsAndRanksPredictably() throws Exception {
        Product current = product("Current", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, activeOwner);
        Product sameTypeSameLockerClose = product("Same type same locker close", new BigDecimal("101.00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, activeOwner);
        Product sameTypeSameLockerFar = product("Same type same locker far", new BigDecimal("140.00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, activeOwner);
        Product sameTypeOtherLocker = product("Same type other locker", new BigDecimal("100.00"), ListingType.SALE, otherLocker, ProductStatus.ACTIVE, activeOwner);
        Product differentTypeSameLocker = product("Different type same locker", new BigDecimal("100.00"), ListingType.RENT, primaryLocker, ProductStatus.ACTIVE, activeOwner);
        product("Hidden", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.HIDDEN, activeOwner);
        product("Sold", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.SOLD, activeOwner);
        product("Rented", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.RENTED, activeOwner);
        product("Locked owner", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, lockedOwner);

        mockMvc.perform(get("/api/v1/products/{id}/related", current.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[0].id").value(sameTypeSameLockerClose.getId()))
                .andExpect(jsonPath("$[1].id").value(sameTypeSameLockerFar.getId()))
                .andExpect(jsonPath("$[2].id").value(sameTypeOtherLocker.getId()))
                .andExpect(jsonPath("$[3].id").value(differentTypeSameLocker.getId()))
                .andExpect(jsonPath("$[?(@.id == " + current.getId() + ")]").isEmpty());
    }

    @Test
    void defaultsToSixAndEnforcesSizeBounds() throws Exception {
        Product current = product("Current", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, activeOwner);
        for (int index = 0; index < 7; index++) {
            product("Related " + index, new BigDecimal("10" + index + ".00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, activeOwner);
        }

        mockMvc.perform(get("/api/v1/products/{id}/related", current.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(6));
        mockMvc.perform(get("/api/v1/products/{id}/related?size=12", current.getId()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(7));
        mockMvc.perform(get("/api/v1/products/{id}/related?size=0", current.getId()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/products/{id}/related?size=13", current.getId()))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/products/{id}/related?size=invalid", current.getId()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void doesNotDiscloseMissingNonActiveOrLockedSourceProducts() throws Exception {
        Product hidden = product("Hidden source", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.HIDDEN, activeOwner);
        Product locked = product("Locked source", new BigDecimal("100.00"), ListingType.SALE, primaryLocker, ProductStatus.ACTIVE, lockedOwner);

        mockMvc.perform(get("/api/v1/products/{id}/related", hidden.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("PRODUCT_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/products/{id}/related", locked.getId()))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("PRODUCT_NOT_FOUND"));
        mockMvc.perform(get("/api/v1/products/{id}/related", 999999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("PRODUCT_NOT_FOUND"));
    }

    private User owner(String suffix, UserStatus status) {
        User user = new User();
        user.setUsername(suffix);
        user.setEmail(suffix + "@test.example");
        user.setPasswordHash("hash");
        user.setFullName(suffix);
        user.setRole(Role.STUDENT);
        user.setStatus(status);
        user.setIdentityVerified(true);
        user.setIdentityReviewedAt(java.time.LocalDateTime.now());
        return userRepository.save(user);
    }

    private Locker locker(String code) {
        Locker locker = new Locker();
        locker.setCode(code);
        locker.setName(code);
        locker.setLocation("Campus");
        return lockerRepository.save(locker);
    }

    private Product product(String title, BigDecimal price, ListingType listingType, Locker locker,
                            ProductStatus status, User owner) {
        Product product = new Product();
        product.setTitle(title);
        product.setPrice(price);
        product.setListingType(listingType);
        product.setCategory(category);
        product.setLocker(locker);
        product.setStatus(status);
        product.setOwner(owner);
        return productRepository.saveAndFlush(product);
    }
}
