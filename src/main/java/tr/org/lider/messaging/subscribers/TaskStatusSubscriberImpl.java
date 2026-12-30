package tr.org.lider.messaging.subscribers;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Dictionary;
import java.util.Hashtable;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import com.fasterxml.jackson.databind.ObjectMapper;

import tr.org.lider.entities.AgentImpl;
import tr.org.lider.entities.CommandExecutionImpl;
import tr.org.lider.entities.CommandExecutionResultImpl;
import tr.org.lider.entities.CommandImpl;
import tr.org.lider.entities.PluginImpl;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.message.service.WsMessageSender;
import tr.org.lider.messaging.enums.ContentType;
import tr.org.lider.messaging.enums.StatusCode;
import tr.org.lider.messaging.messages.ITaskStatusMessage;
import tr.org.lider.models.TaskStatusNotificationImpl;
import tr.org.lider.repositories.AgentRepository;
import tr.org.lider.repositories.CommandExecutionRepository;
import tr.org.lider.repositories.CommandExecutionResultRepository;
import tr.org.lider.services.AgentFileStore;
import tr.org.lider.services.ConfigurationService;
import tr.org.lider.utils.FileCopyUtils;


/**
 * handle task result and send result to lider console
 */
@Component
public class TaskStatusSubscriberImpl implements ITaskStatusSubscriber {

	private static Logger logger = LoggerFactory.getLogger(TaskStatusSubscriberImpl.class);

	/**
	 * Ahenk names the files it sends with their MD5 digest.
	 */
	private static final Pattern MD5_DIGEST = Pattern.compile("[a-fA-F0-9]{32}");

	@Autowired
	private AgentRepository agentRepository;

	@Autowired
	private CommandExecutionRepository commanExecutionRepository;

	@Autowired
	private CommandExecutionResultRepository commandExecutionResultRepository;

	@Autowired
	private ConfigurationService configurationService;

	@Autowired
	private AgentFileStore agentFileStore;

	@Autowired
	private IMessagingService messagingService;
	
	
	@Autowired
	private WsMessageSender messagingTemplate;


	@Override
	public void messageReceived(ITaskStatusMessage message) {

		if (message != null) {
			
			logger.info("Task status subscriber received message from {}", message.getFrom());
			String jid = message.getFrom().split("@")[0];

			String mailSubject = null;
			String mailContent = null;

			try {
				if (message.getResponseData() != null && message.getResponseData().get("mail_send") != null) {
					Boolean mailSend = (Boolean) message.getResponseData().get("mail_send");
					mailSubject = (String) (mailSend != null && mailSend.booleanValue()
							? message.getResponseData().get("mail_subject")
							: null);
					mailContent = (String) (mailSend != null && mailSend.booleanValue()
							? message.getResponseData().get("mail_content")
							: null);
				}
			} catch (Exception e1) {
				logger.error(e1.getMessage(), e1);
			}

			// Find related agent
			List<AgentImpl> agents = agentRepository.findByJid(jid);

			if (agents != null && agents.size() > 0) {

				AgentImpl agent = agents.get(0);
				if (agent != null) {
					// Find related command execution.
					// Here we can use agent DN to find the execution record
					// because (unlike policies) tasks can only be executed for
					// agents on agents!
					try {

						List<CommandExecutionImpl> executions = commanExecutionRepository.findCommandExecutionByTaskAndUid(jid, message.getTaskId());

						CommandExecutionImpl commandExecution = null;

						if (executions != null && executions.size() > 0)
							commandExecution = executions.get(0);

						if (commandExecution == null)
							return;

						CommandExecutionResultImpl result = null;

						if (ContentType.getFileContentTypes().contains(message.getContentType())) {
							// Agent must have sent a file before this message! Find
							// the file by its MD5 digest.
							Object md5 = message.getResponseData() != null ? message.getResponseData().get("md5") : null;
							byte[] data = null;
							if (isValidMd5(md5)) {
								String filePath = configurationService.getFileServerAgentFilePath().replaceFirst("\\{0\\}",
										jid.toLowerCase());
								if (!filePath.endsWith("/"))
									filePath += "/";
								filePath += md5.toString();
								data = agentFile(jid, md5.toString(), filePath);
							} else {
								logger.warn("Task result file of agent {} is ignored, md5 is not a valid digest: {}", jid,
										printable(md5));
							}

							result = new CommandExecutionResultImpl(null, commandExecution, agent.getId(),
									message.getResponseCode(), message.getResponseMessage(), data,
									message.getContentType(), new Date(), mailSubject, mailContent);
						} else {

							byte[] data = new ObjectMapper().writeValueAsBytes(message.getResponseData());

							result = new CommandExecutionResultImpl(null, (CommandExecutionImpl) commandExecution,
									agent.getId(), message.getResponseCode(), message.getResponseMessage(), data,
									message.getContentType(), new Date(), mailSubject, mailContent);
						}

						commandExecution.addCommandExecutionResult(result);

						// Save command execution with result
						result = commandExecutionResultRepository.save(result);

						// Throw an event if the task processing finished
						if (StatusCode.getTaskEndingStates().contains(message.getResponseCode())) {
							Dictionary<String, Object> payload = new Hashtable<String, Object>();
							// Task status message
							payload.put("message", message);
							if (ContentType.getFileContentTypes().contains(message.getContentType())) {
								logger.info("Removing data from the result before sending!");
								// If result contains a file, ignore the file
								// (we should not use XMPP for file transfer!)
								// Instead, Lider Console can query the file by
								// its result ID.
								// result = entityFactory.createCommandExecutionResult(message, result.getId(),
								// commandExecution, agent.getId(), mailSubject, mailContent);

								CommandExecutionImpl c = new CommandExecutionImpl();
								c.setId(commandExecution.getId());
								c.setDn(commandExecution.getDn());
								c.setCreateDate(commandExecution.getCreateDate());
								c.setDnType(commandExecution.getDnType());
								c.setCommand((CommandImpl) commandExecution.getCommand());

								result = new CommandExecutionResultImpl(result.getId(), c, agent.getId(),
										message.getResponseCode(), message.getResponseMessage(), null,
										message.getContentType(), new Date(), mailSubject, mailContent);
							} else {
								logger.info("Sending the result with data!");
							}

							String recipient = result.getCommandExecution().getCommand().getCommandOwnerUid();
							logger.info("Sending task status message to Lider Console. Task: {} Status: {} JID: {}",
									new Object[] { message.getTaskId(), message.getResponseCode(), recipient });

							try {
								if(result.getResponseData()!=null) {
								result.setResponseDataStr(new String(result.getResponseData()));}
								

								PluginImpl p = result.getCommandExecution().getCommand().getTask().getPlugin();
								TaskStatusNotificationImpl notification = new TaskStatusNotificationImpl(recipient,
										p.getName(), p.getVersion(),
										result.getCommandExecution().getCommand().getTask().getCommandClsId(),
										result.getCommandExecution(), result, new Date());

								ObjectMapper mapper = new ObjectMapper();
								mapper.setDateFormat(new SimpleDateFormat("dd-MM-yyyy HH:mm"));
//								messagingService.sendChatMessage(mapper.writeValueAsString(notification),
//										notification.getRecipient());
								
								message.setCommandClsId(result.getCommandExecution().getCommand().getTask().getCommandClsId());
								messagingTemplate.sendMessage("/liderws/task/" + recipient, notification);

							} catch (Exception e) {
								logger.error(e.getMessage(), e);
							}

							logger.info("Handled task status.");

						}
					} catch (Exception e) {
						logger.error(e.getMessage(), e);
					}
				}
			}
		}
	}

	/**
	 * Only a digest is accepted as the file name, so the path can not leave
	 * the directory of the agent.
	 */
	static boolean isValidMd5(Object value) {
		return value instanceof String && MD5_DIGEST.matcher((String) value).matches();
	}

	/**
	 * The file the agent sent: kept by Lider when the agent copied it with a
	 * file token (ahenk 2.1.0 and later), otherwise on the file server.
	 */
	byte[] agentFile(String jid, String md5, String filePath) throws IOException, InterruptedException {
		Optional<byte[]> kept = Optional.empty();
		try {
			kept = agentFileStore.takeResult(jid.toLowerCase(Locale.ROOT), md5);
		} catch (IllegalArgumentException e) {
			// a uid or digest Lider does not keep files for: only the file server can have it
		}
		return kept.isPresent() ? kept.get() : fetchAgentFile(filePath);
	}

	/**
	 * Copies the file sent by the agent from the file server.
	 */
	protected byte[] fetchAgentFile(String remotePath) throws IOException, InterruptedException {
		return new FileCopyUtils().fetchFile(configurationService.getFileServerHost(),
				configurationService.getFileServerPort(), configurationService.getFileServerUsername(),
				configurationService.getFileServerPassword(), remotePath);
	}

	/**
	 * Value written to the log: a line break can not start a new log line.
	 */
	private static String printable(Object value) {
		if (value == null) {
			return "null";
		}
		String text = value.toString().replaceAll("\\p{Cntrl}", "?");
		return text.length() > 100 ? text.substring(0, 100) + "..." : text;
	}
}
