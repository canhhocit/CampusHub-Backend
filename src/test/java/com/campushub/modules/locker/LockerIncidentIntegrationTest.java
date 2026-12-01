package com.campushub.modules.locker;

import com.campushub.common.enums.Role;
import com.campushub.common.enums.UserStatus;
import com.campushub.modules.locker.entity.Compartment;
import com.campushub.modules.locker.entity.CompartmentStatus;
import com.campushub.modules.locker.entity.Locker;
import com.campushub.modules.locker.entity.LockerIncident;
import com.campushub.modules.locker.entity.LockerIncidentSeverity;
import com.campushub.modules.locker.entity.LockerIncidentStatus;
import com.campushub.modules.locker.entity.LockerIncidentType;
import com.campushub.modules.locker.entity.LockerStatus;
import com.campushub.modules.locker.repository.CompartmentRepository;
import com.campushub.modules.locker.repository.LockerIncidentRepository;
import com.campushub.modules.locker.repository.LockerRepository;
import com.campushub.modules.user.entity.User;
import com.campushub.modules.user.repository.UserRepository;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@org.springframework.test.context.ActiveProfiles("test")
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class LockerIncidentIntegrationTest {
    @Autowired private MockMvc mockMvc;
    @Autowired private ObjectMapper objectMapper;
    @Autowired private LockerRepository lockerRepository;
    @Autowired private CompartmentRepository compartmentRepository;
    @Autowired private LockerIncidentRepository lockerIncidentRepository;
    @Autowired private UserRepository userRepository;

    @BeforeEach
    void setUp() {
        createUser("incident_admin", Role.ADMIN);
        createUser("incident_student", Role.STUDENT);
    }

    @Test
    @WithMockUser(username = "incident_admin", roles = "ADMIN")
    void adminCanCreateAndResolveAnIncidentIdempotently() throws Exception {
        Locker locker = saveLocker("INC-RESOLVE");
        MvcResult createResult = mockMvc.perform(post("/api/v1/admin/locker-incidents").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest(locker.getId(), null, "Door will not close"))))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.status").value("OPEN"))
                .andExpect(jsonPath("$.lockerId").value(locker.getId()))
                .andReturn();
        long id = response(createResult).get("id").asLong();

        String resolution = objectMapper.writeValueAsString(Map.of("resolutionNote", "Latch adjusted"));
        MvcResult resolveResult = mockMvc.perform(patch("/api/v1/admin/locker-incidents/" + id + "/resolve").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(resolution))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolutionNote").value("Latch adjusted"))
                .andExpect(jsonPath("$.resolvedByUserId").isNumber())
                .andExpect(jsonPath("$.resolvedAt").isNotEmpty())
                .andReturn();

        MvcResult repeated = mockMvc.perform(patch("/api/v1/admin/locker-incidents/" + id + "/resolve").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(Map.of("resolutionNote", "Ignored repeat"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("RESOLVED"))
                .andExpect(jsonPath("$.resolutionNote").value("Latch adjusted"))
                .andReturn();

        assertEquals(response(resolveResult).get("resolvedAt").asText(), response(repeated).get("resolvedAt").asText());
    }

    @Test
    @WithMockUser(username = "incident_admin", roles = "ADMIN")
    void rejectsCompartmentFromAnotherLockerAndInvalidCreatePayload() throws Exception {
        Locker locker = saveLocker("INC-OWNER-A");
        Locker otherLocker = saveLocker("INC-OWNER-B");
        Compartment compartment = saveCompartment(otherLocker, "C-OTHER", CompartmentStatus.AVAILABLE);

        mockMvc.perform(post("/api/v1/admin/locker-incidents").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest(locker.getId(), compartment.getId(), "Wrong locker"))))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("COMPARTMENT_DOES_NOT_BELONG_TO_LOCKER"));

        mockMvc.perform(post("/api/v1/admin/locker-incidents").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockerId\":0,\"type\":\"DOOR_JAM\",\"severity\":\"HIGH\",\"note\":\" \"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.lockerId").exists())
                .andExpect(jsonPath("$.note").exists());
    }

    @Test
    @WithMockUser(username = "incident_admin", roles = "ADMIN")
    void listFiltersAndPagesNewestFirstWithoutExposingUserDetails() throws Exception {
        Locker firstLocker = saveLocker("INC-LIST-A");
        Locker secondLocker = saveLocker("INC-LIST-B");
        LockerIncident older = saveIncident(firstLocker, "older", LockerIncidentStatus.OPEN);
        LockerIncident newer = saveIncident(firstLocker, "newer", LockerIncidentStatus.RESOLVED);
        saveIncident(secondLocker, "other locker", LockerIncidentStatus.OPEN);
        mockMvc.perform(get("/api/v1/admin/locker-incidents")
                        .param("lockerId", firstLocker.getId().toString())
                        .param("page", "0").param("size", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(2))
                .andExpect(jsonPath("$.content[0].note").value("newer"))
                .andExpect(jsonPath("$.content[0].email").doesNotExist())
                .andExpect(jsonPath("$.content[0].passwordHash").doesNotExist());

        mockMvc.perform(get("/api/v1/admin/locker-incidents")
                        .param("lockerId", firstLocker.getId().toString())
                        .param("status", "OPEN")
                        .param("page", "0").param("size", "20"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.content[0].note").value("older"));

        mockMvc.perform(get("/api/v1/admin/locker-incidents").param("page", "-1"))
                .andExpect(status().isBadRequest());
        mockMvc.perform(get("/api/v1/admin/locker-incidents").param("size", "1000"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.size").value(100));
    }

    @Test
    @WithMockUser(username = "incident_admin", roles = "ADMIN")
    void incidentOperationsDoNotMutateCompartmentStatus() throws Exception {
        Locker locker = saveLocker("INC-NO-MUTATION");
        Compartment compartment = saveCompartment(locker, "C-OCC", CompartmentStatus.OCCUPIED);
        MvcResult create = mockMvc.perform(post("/api/v1/admin/locker-incidents").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(objectMapper.writeValueAsString(createRequest(locker.getId(), compartment.getId(), "Sensor diagnosis"))))
                .andExpect(status().isCreated()).andReturn();
        long id = response(create).get("id").asLong();

        mockMvc.perform(patch("/api/v1/admin/locker-incidents/" + id + "/resolve").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"resolutionNote\":\"Checked without changing slot\"}"))
                .andExpect(status().isOk());

        assertEquals(CompartmentStatus.OCCUPIED,
                compartmentRepository.findById(compartment.getId()).orElseThrow().getStatus());
    }

    @Test
    @WithMockUser(username = "incident_student", roles = "STUDENT")
    void nonAdminsCannotAccessIncidentEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/admin/locker-incidents"))
                .andExpect(status().isForbidden());
        mockMvc.perform(post("/api/v1/admin/locker-incidents").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"lockerId\":1,\"type\":\"DOOR_JAM\",\"severity\":\"HIGH\",\"note\":\"Blocked\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void anonymousUsersCannotAccessIncidentEndpoints() throws Exception {
        mockMvc.perform(get("/api/v1/admin/locker-incidents"))
                .andExpect(status().isUnauthorized());
    }

    private void createUser(String username, Role role) {
        User user = new User();
        user.setUsername(username);
        user.setEmail(username + "@test.example");
        user.setPasswordHash("hash");
        user.setFullName(username);
        user.setRole(role);
        user.setStatus(UserStatus.ACTIVE);
        userRepository.save(user);
    }

    private Locker saveLocker(String code) {
        Locker locker = new Locker();
        locker.setCode(code);
        locker.setName(code);
        locker.setLocation("Test location");
        locker.setStatus(LockerStatus.ACTIVE);
        return lockerRepository.saveAndFlush(locker);
    }

    private Compartment saveCompartment(Locker locker, String code, CompartmentStatus status) {
        Compartment compartment = new Compartment();
        compartment.setLocker(locker);
        compartment.setCode(code);
        compartment.setStatus(status);
        return compartmentRepository.saveAndFlush(compartment);
    }

    private LockerIncident saveIncident(Locker locker, String note, LockerIncidentStatus status) {
        LockerIncident incident = new LockerIncident();
        incident.setLocker(locker);
        incident.setType(LockerIncidentType.OTHER);
        incident.setSeverity(LockerIncidentSeverity.LOW);
        incident.setStatus(status);
        incident.setNote(note);
        if (status == LockerIncidentStatus.RESOLVED) {
            incident.setResolutionNote("resolved");
            incident.setResolvedByUserId(userRepository.findByUsername("incident_admin").orElseThrow().getId());
            incident.setResolvedAt(LocalDateTime.now());
        }
        return lockerIncidentRepository.saveAndFlush(incident);
    }

    private Map<String, Object> createRequest(Long lockerId, Long compartmentId, String note) {
        Map<String, Object> request = new HashMap<>();
        request.put("lockerId", lockerId);
        request.put("compartmentId", compartmentId);
        request.put("type", "DOOR_JAM");
        request.put("severity", "HIGH");
        request.put("note", note);
        return request;
    }

    private JsonNode response(MvcResult result) throws Exception {
        JsonNode node = objectMapper.readTree(result.getResponse().getContentAsString());
        assertNotNull(node);
        return node;
    }
}
