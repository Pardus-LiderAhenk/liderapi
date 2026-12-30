package tr.org.lider.repositories;

import java.util.List;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import tr.org.lider.entities.OperationLogImpl;

public interface OperationLogRepository extends BaseJpaRepository<OperationLogImpl, Long> {

	/**
	 * Records of exactly this user. The user id is a DN, so a partial match
	 * would also return records of other users.
	 */
	Page<OperationLogImpl> findByUserId(String userId, Pageable pageable);

	Page<OperationLogImpl> findByUserIdAndOperationType(String userId, Integer operationType, Pageable pageable);

	/**
	 * Next records after the given id whose request data may contain a
	 * secret, in ascending id order. Used once to mask records written by
	 * older versions.
	 */
	@Query(value = "SELECT * FROM c_operation_log WHERE id > :lastId AND ("
			+ "LOWER(request_data) LIKE '%password%' OR LOWER(request_data) LIKE '%passwd%' "
			+ "OR LOWER(request_data) LIKE '%parola%' OR LOWER(request_data) LIKE '%secret%' "
			+ "OR LOWER(request_data) LIKE '%token%' OR LOWER(request_data) LIKE '%pkey%' "
			+ "OR LOWER(request_data) LIKE '%privatekey%' OR LOWER(request_data) LIKE '%authkey%') "
			+ "ORDER BY id LIMIT :limit", nativeQuery = true)
	List<OperationLogImpl> findSensitiveAfter(@Param("lastId") long lastId, @Param("limit") int limit);

}
