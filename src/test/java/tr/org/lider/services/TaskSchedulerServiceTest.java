package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.util.HashMap;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import tr.org.lider.entities.CommandExecutionImpl;
import tr.org.lider.entities.CommandImpl;
import tr.org.lider.entities.PluginImpl;
import tr.org.lider.entities.TaskImpl;
import tr.org.lider.message.service.IMessagingService;
import tr.org.lider.messaging.enums.Protocol;
import tr.org.lider.messaging.messages.ExecuteTaskMessageImpl;
import tr.org.lider.messaging.messages.FileServerConf;
import tr.org.lider.messaging.messages.ILiderMessage;
import tr.org.lider.repositories.CommandExecutionRepository;
import tr.org.lider.repositories.CommandRepository;
import tr.org.lider.repositories.TaskRepository;
import tr.org.lider.utils.ResponseFactoryService;

@ExtendWith(MockitoExtension.class)
class TaskSchedulerServiceTest {

	@Mock
	private TaskRepository taskRepository;
	@Mock
	private CommandExecutionRepository commandExecutionRepository;
	@Mock
	private CommandRepository commandRepository;
	@Mock
	private IMessagingService messagingService;
	@Mock
	private ConfigurationService configurationService;
	@Mock
	private FileServerConfProvider fileServerConfProvider;
	@Mock
	private ResponseFactoryService responseFactoryService;

	@InjectMocks
	private TaskSchedulerService taskSchedulerService;

	@Test
	void taskPart_sendsFileServerSettingsChosenForTheTask() throws Throwable {
		PluginImpl plugin = new PluginImpl();
		plugin.setUsesFileTransfer(true);
		TaskImpl task = new TaskImpl(5L, plugin, "CHECK_PACKAGE", new HashMap<>(), false, null, null, null, true);
		CommandImpl command = new CommandImpl();
		command.setId(9L);
		command.setTask(task);
		CommandExecutionImpl execution = new CommandExecutionImpl();
		execution.setCommand(command);
		execution.setUid("Ahenk-1");
		FileServerConf conf = new FileServerConf(new HashMap<>(), Protocol.SSH);

		when(taskRepository.findByTaskId()).thenReturn(List.of(5));
		when(commandExecutionRepository.findCommandExecution(5L)).thenReturn(List.of(execution));
		when(configurationService.getClientSize()).thenReturn(10);
		when(commandRepository.findCommandId(9L)).thenReturn(List.of(command));
		when(taskRepository.findByTask(5L)).thenReturn(List.of(task));
		when(fileServerConfProvider.forTask("CHECK_PACKAGE", "Ahenk-1", 5L, false)).thenReturn(conf);

		taskSchedulerService.sendScheduledTaskMesasage();

		ArgumentCaptor<ILiderMessage> message = ArgumentCaptor.forClass(ILiderMessage.class);
		verify(messagingService).sendMessage(message.capture());
		assertSame(conf, ((ExecuteTaskMessageImpl) message.getValue()).getFileServerConf());
		verify(configurationService, never()).getFileServerConf(anyString());
	}
}
