package com.corpbank.client.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import org.hibernate.proxy.HibernateProxy;

import java.time.Instant;
import java.util.Objects;
import java.util.UUID;

@Entity
@Table(name = "manager_assignments", schema = "client_profile")
public class ManagerAssignment {

    @Id
    @Column(name = "assignment_id", nullable = false, updatable = false)
    private UUID assignmentId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "client_id", nullable = false)
    private Client client;

    @Column(name = "manager_tab_number", nullable = false, length = 64)
    private String managerTabNumber;

    @Column(name = "department_code", nullable = false, length = 64)
    private String departmentCode;

    @Column(name = "is_active", nullable = false)
    private boolean active;

    @Column(name = "assigned_at", nullable = false, updatable = false)
    private Instant assignedAt;

    protected ManagerAssignment() {
    }

    public ManagerAssignment(Client client, String managerTabNumber, String departmentCode) {
        this.assignmentId = UUID.randomUUID();
        this.client = client;
        this.managerTabNumber = managerTabNumber;
        this.departmentCode = departmentCode;
        this.active = true;
        this.assignedAt = Instant.now();
    }

    public void deactivate() {
        this.active = false;
    }

    public UUID getAssignmentId() {
        return assignmentId;
    }

    public Client getClient() {
        return client;
    }

    public String getManagerTabNumber() {
        return managerTabNumber;
    }

    public String getDepartmentCode() {
        return departmentCode;
    }

    public boolean isActive() {
        return active;
    }

    public Instant getAssignedAt() {
        return assignedAt;
    }

    @Override
    public final boolean equals(Object o) {
        if (this == o) {
            return true;
        }
        if (o == null) {
            return false;
        }
        Class<?> oEffectiveClass = o instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass() : o.getClass();
        Class<?> thisEffectiveClass = this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass() : this.getClass();
        if (thisEffectiveClass != oEffectiveClass) {
            return false;
        }
        ManagerAssignment other = (ManagerAssignment) o;
        return getAssignmentId() != null && Objects.equals(getAssignmentId(), other.getAssignmentId());
    }

    @Override
    public final int hashCode() {
        return this instanceof HibernateProxy proxy
                ? proxy.getHibernateLazyInitializer().getPersistentClass().hashCode()
                : getClass().hashCode();
    }
}
