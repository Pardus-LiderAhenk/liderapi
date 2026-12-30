package tr.org.lider.services;

/**
 * Thrown when a task parameter can not be sent to agents. The message is shown to the user.
 */
public class InvalidTaskParameterException extends IllegalArgumentException {

	private static final long serialVersionUID = 1L;

	public InvalidTaskParameterException(String message) {
		super(message);
	}
}
