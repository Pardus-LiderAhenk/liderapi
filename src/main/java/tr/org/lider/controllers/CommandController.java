

package tr.org.lider.controllers;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.security.access.annotation.Secured;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.responses.ApiResponses;
import io.swagger.v3.oas.annotations.tags.Tag;
import tr.org.lider.entities.CommandExecutionResultImpl;
import tr.org.lider.entities.CommandImpl;
import tr.org.lider.services.CommandService;
import tr.org.lider.services.TaskAccessService;
import tr.org.lider.constant.RoleConstants;

@Secured({RoleConstants.ROLE_ADMIN, RoleConstants.ROLE_COMPUTERS })
@RestController
@RequestMapping("/api/command")
@Tag(name = "command-service", description = "Command Service Controller")
public class CommandController {

	@Autowired
	CommandService commandService;

	@Autowired
	TaskAccessService taskAccessService;
	
	@GetMapping(value = "/dn/{dn}")
	public ResponseEntity<List<CommandImpl>> findAllCommandByDNList(@PathVariable String dn) {
		return ResponseEntity
				.status(HttpStatus.OK)
				.body(commandService.getExecutedTasks(dn));
	}
	
	
	@Operation(summary = "execution command", description = "", tags = { "command-service" })
	@ApiResponses(value = { 
			  @ApiResponse(responseCode = "200", description = "Command executed."),
			  @ApiResponse(responseCode = "417", description = "Command could not be run. Unexpected error occured.", 
			    content = @Content(schema = @Schema(implementation = String.class))) })
	@GetMapping(value = "/command-execution-result/id/{id}",produces = MediaType.APPLICATION_JSON_VALUE)
	public ResponseEntity<CommandExecutionResultImpl>   getCommandExecutionResult(@PathVariable Long id) {
		CommandExecutionResultImpl cer =  commandService.getCommandExecutionResultByID(id);
		CommandImpl command = cer != null && cer.getCommandExecution() != null
				? cer.getCommandExecution().getCommand() : null;
		if (!taskAccessService.canManage(command)) {
			return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
		}
		if (cer == null) {
			return ResponseEntity.notFound().build();
		}
		if(cer.getResponseData() != null)
			cer.setResponseDataStr((new String(cer.getResponseData())));
		return ResponseEntity
				.status(HttpStatus.OK)
				.body(cer);
	}

}