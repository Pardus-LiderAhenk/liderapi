package tr.org.lider.services;

import java.util.Arrays;
import java.util.List;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;

import tr.org.lider.entities.OperationLogImpl;
import tr.org.lider.repositories.OperationLogRepository;
import tr.org.lider.utils.SensitiveDataMasker;

/**
 * Masks secrets in operation logs written by older versions. Runs once
 * after every start in its own thread, so the start is not delayed. Records
 * that are already masked do not change, so a second run updates nothing.
 */
@Service
public class OperationLogMaskingService {

	static final int CHUNK_SIZE = 500;

	private static final Logger logger = LoggerFactory.getLogger(OperationLogMaskingService.class);

	@Autowired
	private OperationLogRepository operationLogRepository;

	@EventListener(ApplicationReadyEvent.class)
	public void onApplicationReady() {
		Thread thread = new Thread(this::maskInBackground, "operation-log-masking");
		thread.setDaemon(true);
		thread.start();
	}

	private void maskInBackground() {
		try {
			int count = maskExistingLogs();
			if (count > 0) {
				logger.info("Secrets were masked in {} existing operation log records", count);
			}
		} catch (Exception e) {
			logger.error("Existing operation logs could not be masked: {}", e.getMessage());
		}
	}

	/**
	 * Reads the records that may contain a secret in chunks of 500, by
	 * ascending id, and saves the ones whose masked data differs.
	 *
	 * @return number of updated records
	 */
	public int maskExistingLogs() {
		int updated = 0;
		long lastId = 0;
		while (true) {
			List<OperationLogImpl> rows = operationLogRepository.findSensitiveAfter(lastId, CHUNK_SIZE);
			if (rows == null || rows.isEmpty()) {
				return updated;
			}
			for (OperationLogImpl row : rows) {
				lastId = Math.max(lastId, row.getId());
				try {
					byte[] masked = SensitiveDataMasker.mask(row.getRequestData());
					if (!Arrays.equals(masked, row.getRequestData())) {
						row.setRequestData(masked);
						operationLogRepository.save(row);
						updated++;
					}
				} catch (Exception e) {
					logger.warn("Operation log {} could not be masked: {}", row.getId(), e.getMessage());
				}
			}
		}
	}
}
