package com.testeBanda.testador.repository;

import com.testeBanda.testador.models.Child;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ChildRepository extends JpaRepository<Child, String> {
}
