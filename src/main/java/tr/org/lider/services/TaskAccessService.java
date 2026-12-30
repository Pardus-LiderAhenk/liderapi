package tr.org.lider.services;

import java.util.List;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

import tr.org.lider.constant.RoleConstants;
import tr.org.lider.entities.CommandImpl;
import tr.org.lider.entities.PluginTask;
import tr.org.lider.security.User;

/**
 * Whose task the logged in user may read, change or run again. The numbers of tasks and results are
 * sequential: without this check anyone with ROLE_COMPUTERS reaches the tasks of everyone.
 */
@Service
public class TaskAccessService {

	@Autowired
	private PluginTaskService pluginTaskService;

	/**
	 * An admin manages every task, others only those they sent. A command that does not exist belongs to nobody,
	 * so others cannot tell it from the command of someone else.
	 */
	public boolean canManage(CommandImpl command) {
		User user = AuthenticationService.getUser();
		if (isAdmin(user)) {
			return true;
		}
		// TaskService writes getName() as the owner, it may differ from the name typed at login
		return command != null && command.getCommandOwnerUid() != null
				&& command.getCommandOwnerUid().equals(user.getName());
	}

	/**
	 * A new schedule runs the task again: the sender must still have the role that sending it needs, for example
	 * ROLE_SCRIPT for a script.
	 */
	public boolean canRunAgain(CommandImpl command) {
		if (!canManage(command)) {
			return false;
		}
		User user = AuthenticationService.getUser();
		if (isAdmin(user)) {
			return true;
		}
		if (command.getTask() == null) {
			return false;
		}
		List<PluginTask> tasks = pluginTaskService.findPluginTaskByCommandID(command.getTask().getCommandClsId());
		return tasks != null && !tasks.isEmpty() && tasks.get(0).getRole() != null
				&& user.getRoles().contains(tasks.get(0).getRole());
	}

	private static boolean isAdmin(User user) {
		return user.getRoles().contains(RoleConstants.ROLE_ADMIN);
	}
}
