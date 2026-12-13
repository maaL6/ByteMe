package org.example.repository;

import jakarta.persistence.EntityManager;
import org.hibernate.engine.spi.EntityKey;
import org.hibernate.engine.spi.PersistenceContext;
import org.hibernate.engine.spi.SessionImplementor;
import org.hibernate.persister.entity.EntityPersister;

/**
 * Synchronizes a single managed entity in Hibernate's L1 cache after a direct
 * bulk/native UPDATE without clearing unrelated managed entities.
 */
final class PersistenceContextSync {
    private PersistenceContextSync() {
    }

    static <T> void refreshIfManaged(EntityManager entityManager, Class<T> entityClass, long id) {
        SessionImplementor session = entityManager.unwrap(SessionImplementor.class);
        PersistenceContext persistenceContext = session.getPersistenceContextInternal();
        EntityPersister persister = session.getFactory()
                .getMappingMetamodel()
                .getEntityDescriptor(entityClass);
        EntityKey entityKey = session.generateEntityKey(id, persister);
        Object managed = persistenceContext.getEntity(entityKey);
        if (entityClass.isInstance(managed) && entityManager.contains(managed)) {
            entityManager.refresh(managed);
        }
    }
}
