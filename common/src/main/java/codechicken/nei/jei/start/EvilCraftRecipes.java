package codechicken.nei.jei.start;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * EvilCraft's spirit furnace recipes come from the server. After you join, it sends one packet per recipe, and when the
 * last one arrives the client passes the whole list to a callback that EvilCraft's JEI plugin sets in registerRecipes.
 * With JEI's own start that callback was always set by then. When NEI loads JEI in the background (an installed JEI
 * here, NEI's built-in one in the host's copy of this class), the packets can arrive first: the callback is still null,
 * the call throws (the packet handler swallows the error) and the recipes stay in EvilCraft's list. {@link #recover()}
 * passes them on once the plugins have registered their recipes.
 * <p>
 * It uses reflection, so a missing EvilCraft or renamed fields only skip it.
 */
final class EvilCraftRecipes {
	private static final Logger LOGGER = LogManager.getLogger();
	private static final String LOADER = "org.cyclops.evilcraftcompat.modcompat.jei.JeiCompatLoader";
	private static final String PLUGIN = "org.cyclops.evilcraftcompat.modcompat.jei.JEIEvilCraftConfig";

	private EvilCraftRecipes() {}

	/** On the client thread, after registerRecipes. The packets all come at once on join, so the list is complete by then. */
	@SuppressWarnings({"unchecked", "rawtypes"})
	static void recover() {
		Class<?> loader;
		try {
			loader = Class.forName(LOADER, false, EvilCraftRecipes.class.getClassLoader());
		} catch (ClassNotFoundException e) {
			return; // EvilCraft isn't installed
		}
		try {
			Field pending = loader.getDeclaredField("SPIRIT_FURNACE_RECIPES");
			pending.setAccessible(true);
			List<?> recipes = (List<?>) pending.get(null);
			if (recipes == null || recipes.isEmpty()) {
				return;
			}
			Class<?> plugin = Class.forName(PLUGIN, true, loader.getClassLoader());
			Consumer registrar = (Consumer) plugin.getField("SPIRIT_FURNACE_RECIPES_REGISTRAR").get(null);
			if (registrar == null) {
				return;
			}
			List<Object> copy = new ArrayList<>(recipes);
			pending.set(null, null);
			registrar.accept(copy);
			LOGGER.info("NEI gave JEI {} EvilCraft spirit furnace recipes that arrived before EvilCraft's JEI plugin was ready", copy.size());
		} catch (ReflectiveOperationException | RuntimeException e) {
			LOGGER.warn("NEI could not give JEI the EvilCraft spirit furnace recipes that arrived early: {}", e.toString());
		}
	}
}
