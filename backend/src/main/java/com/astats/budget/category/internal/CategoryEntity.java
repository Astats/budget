package com.astats.budget.category.internal;

import com.astats.budget.category.CategoryBackup;
import com.astats.budget.shared.Kind;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.TenantId;
import org.jspecify.annotations.Nullable;

/** A category of one user. Hibernate fills {@code userId} on insert and filters every query by it. */
@Entity
@Table(name = "categories")
class CategoryEntity {

    @Id
    private UUID id;

    @TenantId
    @Column(updatable = false)
    private @Nullable UUID userId;

    private String name;

    @Column(updatable = false)
    private Kind kind;

    private String color;
    private String icon;
    private int sortOrder;

    @Version
    private @Nullable Long version;

    @Column(updatable = false)
    private Instant createdAt;

    private Instant updatedAt;
    private @Nullable Instant deletedAt;

    @SuppressWarnings("NullAway.Init") // reason: Hibernate fills the fields after calling this
    protected CategoryEntity() {}

    CategoryEntity(UUID id, Kind kind, String name, String color, String icon, int sortOrder, Instant now) {
        this.id = id;
        this.kind = kind;
        this.name = name;
        this.color = color;
        this.icon = icon;
        this.sortOrder = sortOrder;
        this.createdAt = now;
        this.updatedAt = now;
    }

    /** A restored category, as it was but with a new id. */
    CategoryEntity(UUID id, CategoryBackup.Stored stored) {
        this(
                id,
                stored.kind(),
                stored.name(),
                stored.color(),
                stored.icon().key(),
                stored.sortOrder(),
                stored.createdAt());
        this.updatedAt = stored.updatedAt();
        this.deletedAt = stored.deletedAt();
    }

    UUID id() {
        return id;
    }

    @Nullable UUID userId() {
        return userId;
    }

    String name() {
        return name;
    }

    Kind kind() {
        return kind;
    }

    String color() {
        return color;
    }

    String icon() {
        return icon;
    }

    int sortOrder() {
        return sortOrder;
    }

    @Nullable Long version() {
        return version;
    }

    Instant createdAt() {
        return createdAt;
    }

    Instant updatedAt() {
        return updatedAt;
    }

    @Nullable Instant deletedAt() {
        return deletedAt;
    }

    void change(String newName, String newColor, String newIcon, Instant now) {
        this.name = newName;
        this.color = newColor;
        this.icon = newIcon;
        this.updatedAt = now;
    }

    /** Takes over another version of this category, perhaps with another name. */
    void replaceWith(CategoryBackup.Stored other, String newName) {
        this.name = newName;
        this.color = other.color();
        this.icon = other.icon().key();
        this.sortOrder = other.sortOrder();
        this.updatedAt = other.updatedAt();
        this.deletedAt = other.deletedAt();
    }

    /** Leaves the version alone if the position is the same. */
    void moveTo(int position, Instant now) {
        if (sortOrder != position) {
            this.sortOrder = position;
            this.updatedAt = now;
        }
    }

    /** Soft delete: the row stays, and every normal query skips it (BUILD_PLAN §4.2). */
    void delete(Instant now) {
        this.deletedAt = now;
        this.updatedAt = now;
    }

    void restore(Instant now) {
        this.deletedAt = null;
        this.updatedAt = now;
    }
}
