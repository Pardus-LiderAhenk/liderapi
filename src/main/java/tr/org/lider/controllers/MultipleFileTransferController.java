package tr.org.lider.controllers;

import java.io.IOException;
import java.io.UnsupportedEncodingException;
import java.util.Map;
import java.util.List;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.xml.bind.DatatypeConverter;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.annotation.Secured;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.bind.annotation.RestController;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import tr.org.lider.constant.RoleConstants;
import tr.org.lider.entities.PluginTask;
import tr.org.lider.models.ConfigParams;
import tr.org.lider.repositories.PluginTaskRepository;
import tr.org.lider.services.AgentFileStore;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.services.TaskService;
import tr.org.lider.utils.FileCopyUtils;
import tr.org.lider.utils.IRestResponse;

/**
 *  Task execute for file transfer. This controller encoded data convert to string and send to file server
 * @author <a href="mailto:tuncay.colak@tubitak.gov.tr">Tuncay ÇOLAK</a>
 *
 */

@Secured({RoleConstants.ROLE_ADMIN, RoleConstants.ROLE_COMPUTERS })
@RestController
@RequestMapping("/api/file-transfer/task")
@Tag(name="File Transfer Task",description="File Transfer Rest Service")
public class MultipleFileTransferController {
	Logger logger = LoggerFactory.getLogger(MultipleFileTransferController.class);
	
	@Autowired
	public TaskService taskService;
	
	@Autowired
	ConfigurationService configurationService;

	@Autowired
	PluginTaskRepository pluginTaskRepository;

	@Autowired
	AgentFileStore agentFileStore;

	/** ssh: agents copy the file from the file server; lider: also from Lider, with the token of the task */
	@Value("${lider.agent-file.transfer:ssh}")
	private String transfer;

	@Secured({ RoleConstants.ROLE_ADMIN, RoleConstants.ROLE_FILE_TRANSFER })
	@Operation(summary = "Gets running files during file transfer ", description = "", tags = { "file-transfer" })
	@ApiResponses(value = { 
			  @ApiResponse(responseCode = "200", description = ""),
			  @ApiResponse(responseCode = "417",description = "Could not get execute tasks.Unexpected error occured",
		  		 content = @Content(schema = @Schema(implementation = String.class))) })
	@PostMapping(value="/execute")
	public ResponseEntity<IRestResponse> executeTask(@RequestBody PluginTask requestBody, HttpServletRequest request)
			throws UnsupportedEncodingException {

		String endpoint = "/api/file-transfer/task/execute";
		List<PluginTask> task = pluginTaskRepository.findByCommandId(requestBody.getCommandId());

		if (task.isEmpty()) {
			logger.warn("Unknown commandId '{}' on endpoint '{}'", requestBody.getCommandId(), endpoint);
			return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
		}

		String requiredRole = task.getFirst().getRole();

		if (!RoleConstants.ROLE_FILE_TRANSFER.equals(requiredRole)) {
			logger.warn("CommandId '{}' role mismatch on '{}'. Expected: '{}', Found: '{}'",
					requestBody.getCommandId(), endpoint, RoleConstants.ROLE_FILE_TRANSFER, requiredRole);
			return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
		}

		Map<String, Object> parameterMap = requestBody.getParameterMap();
		String encodedFile = (String) parameterMap.get("encodedFile");
		byte[] fileAsByteArr = DatatypeConverter.parseBase64Binary(encodedFile);
		
		ConfigParams params = configurationService.getConfigParams();
		String destPath = params.getFileServerAgentFilePath().replace("{0}", "lider");
		String absPathOfRemoteFile = null;

		if ("lider".equalsIgnoreCase(transfer)) {
			// agents of 2.1.0 and later copy the file from Lider with the token of the task
			String md5;
			try {
				md5 = agentFileStore.saveShared(fileAsByteArr);
			} catch (IOException e) {
				logger.error("Lider could not keep the file to share: {}", e.getMessage());
				return ResponseEntity.status(HttpStatus.EXPECTATION_FAILED).build();
			}
			// older agents copy it from the file server
			try {
				logger.info("Sending file to file server");
				absPathOfRemoteFile = sendToFileServer(params, fileAsByteArr, destPath);
			} catch (IOException | InterruptedException e) {
				if (e instanceof InterruptedException) {
					Thread.currentThread().interrupt();
				}
				logger.warn("File could not be sent to the file server, only agents that copy files with Lider "
						+ "can get it: {}", e.getMessage());
				absPathOfRemoteFile = (destPath.endsWith("/") ? destPath : destPath + "/") + md5;
			}
		} else {
			// Send file to file server
			logger.info("Sending file to file server");
			try {
				absPathOfRemoteFile = sendToFileServer(params, fileAsByteArr, destPath);
			} catch (IOException | InterruptedException e) {
				// TODO Auto-generated catch block
				e.printStackTrace();
				HttpHeaders headers = new HttpHeaders();
				return ResponseEntity
						.status(HttpStatus.EXPECTATION_FAILED)
						.headers(headers)
						.build();
			}
		}
		
		logger.info("Putting remote path and removing encoded file at parameter map");
		parameterMap.put("remotePath", absPathOfRemoteFile);
		parameterMap.remove("encodedFile");
		
		logger.info("Request received. URL: '/lider/task/execute' Body: {}", requestBody);
		
		IRestResponse restResponse = taskService.execute(requestBody);
		logger.debug("Completed processing request, returning result: {}", restResponse.toJson());
		
		return ResponseEntity
				.status(HttpStatus.OK)
				.body(restResponse);
				
	}

	/**
	 * Copies the file to the file server and returns its path there.
	 */
	String sendToFileServer(ConfigParams params, byte[] file, String destPath)
			throws IOException, InterruptedException {
		return new FileCopyUtils().sendFile(
				params.getFileServerHost(), 
				params.getFileServerPort(),
				params.getFileServerUsername(), 
				params.getFileServerPassword(),
				file, 
				destPath);
	}
}
