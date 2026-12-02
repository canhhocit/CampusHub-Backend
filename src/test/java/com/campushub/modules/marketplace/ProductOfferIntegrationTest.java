package com.campushub.modules.marketplace;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.modules.marketplace.entity.Category;
import com.campushub.modules.marketplace.entity.ListingType;
import com.campushub.modules.marketplace.entity.Product;
import com.campushub.modules.marketplace.entity.ProductOffer;
import com.campushub.modules.marketplace.entity.ProductOfferStatus;
import com.campushub.modules.marketplace.entity.ProductStatus;
import com.campushub.modules.marketplace.repository.CategoryRepository;
import com.campushub.modules.marketplace.repository.ProductOfferRepository;
import com.campushub.modules.marketplace.repository.ProductRepository;
import com.campushub.modules.notification.entity.Notification;
import com.campushub.modules.notification.repository.NotificationRepository;
import com.campushub.modules.order.repository.OrderRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.junit.jupiter.api.AfterEach;
import org.springframework.data.domain.PageRequest;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
class ProductOfferIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper mapper;
    @Autowired UserRepository userRepository;
    @Autowired CategoryRepository categoryRepository;
    @Autowired ProductRepository productRepository;
    @Autowired ProductOfferRepository offerRepository;
    @Autowired OrderRepository orderRepository;
    @Autowired NotificationRepository notificationRepository;

    private User buyer;
    private User seller;
    private User outsider;
    private Product product;
    private Category category;

    @BeforeEach
    void setUp() {
        buyer = user("offer-buyer");
        seller = user("offer-seller");
        outsider = user("offer-outsider");
        category = new Category();
        category.setName("Offer category " + UUID.randomUUID());
        category.setSlug("offer-" + UUID.randomUUID());
        category.setActive(true);
        category = categoryRepository.save(category);
        product = new Product();
        product.setTitle("Offer product");
        product.setCategory(category);
        product.setOwner(seller);
        product.setPrice(new BigDecimal("100000.00"));
        product.setListingType(ListingType.SALE);
        product.setStatus(ProductStatus.ACTIVE);
        product = productRepository.save(product);
    }

    @AfterEach
    void cleanUp() {
        var offers = offerRepository.findAllByProductId(product.getId());
        offerRepository.deleteAll(offers);
        for (ProductOffer offer : offers) {
            if (offer.getAcceptedOrder() != null) {
                orderRepository.delete(offer.getAcceptedOrder());
            }
        }
        deleteNotifications(buyer);
        deleteNotifications(seller);
        deleteNotifications(outsider);
        productRepository.delete(product);
        categoryRepository.delete(category);
        userRepository.delete(buyer);
        userRepository.delete(seller);
        userRepository.delete(outsider);
    }

    private void deleteNotifications(User user) {
        var notifications = notificationRepository
                .findByUserIdOrderByCreatedAtDesc(user.getId(), PageRequest.of(0, 100))
                .getContent();
        notificationRepository.deleteAll(notifications);
    }

    @Test
    void createCounterAcceptCreatesDraftOrder() throws Exception {
        long offerId = createOffer("80000.00");

        mvc.perform(post("/api/v1/offers/" + offerId + "/counter")
                        .with(auth(seller))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":85000.00}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("COUNTERED"))
                .andExpect(jsonPath("$.counterCount").value(1));

        mvc.perform(post("/api/v1/offers/" + offerId + "/accept").with(auth(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"))
                .andExpect(jsonPath("$.acceptedOrderId").isNumber());

        ProductOffer offer = offerRepository.findById(offerId).orElseThrow();
        assertEquals(ProductOfferStatus.ACCEPTED, offer.getStatus());
        assertEquals(new BigDecimal("85000.00"), offer.getAmount());
        assertNotNull(offer.getAcceptedOrder());
    }

    @Test
    void expiredOfferIsPersistedAndDoesNotBlockANewOffer() throws Exception {
        long expiredOfferId = createOffer("80000.00");
        ProductOffer offer = offerRepository.findById(expiredOfferId).orElseThrow();
        offer.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        offerRepository.saveAndFlush(offer);

        mvc.perform(post("/api/v1/offers/" + expiredOfferId + "/cancel").with(auth(buyer)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("OFFER_EXPIRED"));

        assertEquals(ProductOfferStatus.EXPIRED,
                offerRepository.findById(expiredOfferId).orElseThrow().getStatus());
        createOffer("79000.00");
    }

    @Test
    void acceptedOfferCannotBeReadByAnUnrelatedUser() throws Exception {
        long offerId = createOffer("80000.00");
        mvc.perform(post("/api/v1/offers/" + offerId + "/accept").with(auth(seller)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("ACCEPTED"));

        mvc.perform(post("/api/v1/offers/" + offerId + "/accept").with(auth(outsider)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("OFFER_UNAUTHORIZED"));
    }

    @Test
    void acceptingCounterOfferNotifiesSellerWithSpecificTitle() throws Exception {
        long offerId = createOffer("80000.00");
        mvc.perform(post("/api/v1/offers/" + offerId + "/counter")
                        .with(auth(seller))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":85000.00}"))
                .andExpect(status().isOk());

        mvc.perform(post("/api/v1/offers/" + offerId + "/accept").with(auth(buyer)))
                .andExpect(status().isOk());

        var sellerNotifications = notificationRepository
                .findByUserIdOrderByCreatedAtDesc(seller.getId(), PageRequest.of(0, 100))
                .getContent();
        var buyerNotifications = notificationRepository
                .findByUserIdOrderByCreatedAtDesc(buyer.getId(), PageRequest.of(0, 100))
                .getContent();
        assertTrue(sellerNotifications.stream().anyMatch(notification ->
                notification.getTitle().equals("Offer accepted")
                        && notification.getMessage().contains("seller confirmation")));
        assertTrue(sellerNotifications.stream().anyMatch(notification ->
                notification.getTitle().equals("New offer")));
        assertFalse(buyerNotifications.stream().anyMatch(notification ->
                notification.getTitle().equals("Offer accepted")));
    }

    @Test
    void counterLimitIsTwo() throws Exception {
        long offerId = createOffer("80000.00");
        for (int i = 1; i <= 2; i++) {
            mvc.perform(post("/api/v1/offers/" + offerId + "/counter")
                            .with(auth(seller))
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"amount\":" + (85000 + i * 1000) + ".00}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/v1/offers/" + offerId + "/counter")
                        .with(auth(seller))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":90000.00}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_COUNTER_LIMIT_REACHED"));
    }

    @Test
    void onlyBuyerCanCancelAndOnlySellerCanReject() throws Exception {
        long offerId = createOffer("80000.00");
        mvc.perform(post("/api/v1/offers/" + offerId + "/cancel").with(auth(seller)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("OFFER_UNAUTHORIZED"));
        mvc.perform(post("/api/v1/offers/" + offerId + "/reject").with(auth(buyer)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("OFFER_UNAUTHORIZED"));
        mvc.perform(post("/api/v1/offers/" + offerId + "/cancel").with(auth(buyer)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("CANCELLED"));
    }

    @Test
    void duplicateActiveOfferIsRejected() throws Exception {
        createOffer("80000.00");
        mvc.perform(post("/api/v1/offers/products/" + product.getId())
                        .with(auth(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":79000.00}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("OFFER_ACTIVE_EXISTS"));
    }

    private long createOffer(String amount) throws Exception {
        var result = mvc.perform(post("/api/v1/offers/products/" + product.getId())
                        .with(auth(buyer))
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"amount\":" + amount + "}"))
                .andExpect(status().isCreated())
                .andReturn();
        return mapper.readTree(result.getResponse().getContentAsString()).get("id").asLong();
    }

    private User user(String prefix) {
        User user = new User();
        user.setUsername(prefix + "-" + UUID.randomUUID().toString().substring(0, 8));
        user.setEmail(UUID.randomUUID() + "@test.local");
        user.setPasswordHash("hash");
        user.setFullName(prefix);
        user.setRole(Role.STUDENT);
        user.setStatus(UserStatus.ACTIVE);
        user.setIdentityVerified(true);
        user.setIdentityReviewedAt(LocalDateTime.now());
        return userRepository.save(user);
    }

    private RequestPostProcessor auth(User user) {
        return SecurityMockMvcRequestPostProcessors.user(user.getUsername()).roles(user.getRole().name());
    }
}
