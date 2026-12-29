package com.campushub.modules.identity.repository;

import com.campushub.modules.identity.entity.IdentityMedia;
import org.springframework.data.jpa.repository.JpaRepository;
import java.util.UUID;

public interface IdentityMediaRepository extends JpaRepository<IdentityMedia, UUID> {}
