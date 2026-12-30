package tr.org.lider.services;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class RemoteSshServiceTest {

	@Test
	@DisplayName("The shared service keeps no state, a request can not use the password of another one")
	void keepsNoState() {
		List<String> fields = Arrays.stream(RemoteSshService.class.getDeclaredFields())
				.filter(field -> !field.isSynthetic() && !Modifier.isStatic(field.getModifiers()))
				.map(Field::getName)
				.toList();

		assertEquals(List.of(), fields);
	}
}
