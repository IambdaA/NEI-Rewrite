package codechicken.nei.client;

import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.Filter;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.filter.AbstractFilter;

/**
 * The fluid display items have no model files, because they are made at run time for whatever fluids the pack has. The
 * model loader of 1.20.1 and 1.21.1 tries to load a model for every item and logs a warning with a stack trace for each
 * one that has none, hundreds of lines in a big pack. Nothing draws these models, so this drops exactly those warnings
 * and leaves every other model warning alone.
 */
final class FluidModelLogFilter extends AbstractFilter {

    private static boolean installed;

    private FluidModelLogFilter() {
        super(Filter.Result.DENY, Filter.Result.NEUTRAL);
    }

    static synchronized void install() {
        if (installed) return;
        installed = true;
        try {
            if (LogManager.getLogger("net.minecraft.client.resources.model.ModelBakery") instanceof org.apache.logging.log4j.core.Logger logger) {
                logger.addFilter(new FluidModelLogFilter());
            }
        } catch (RuntimeException | LinkageError e) {
            // a log setup without log4j core: the warnings stay
        }
    }

    @Override
    public Result filter(LogEvent event) {
        if (event.getLevel() != Level.WARN || event.getMessage() == null) return Result.NEUTRAL;
        return isFluidModel(event.getMessage().getFormattedMessage()) || isFluidModel(event.getThrown() == null ? null : event.getThrown().getMessage())
                ? Result.DENY
                : Result.NEUTRAL;
    }

    private static boolean isFluidModel(String text) {
        return text != null && (text.contains("notenoughitems:fluid/") || text.contains("notenoughitems:item/fluid/")
                || text.contains("notenoughitems:models/item/fluid/"));
    }
}
