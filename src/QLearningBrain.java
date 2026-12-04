import java.io.*;
import java.util.HashMap;
import java.util.Map;

public class QLearningBrain
{
    private static Map<String, double[]> _QTable = new HashMap<>();

    private static boolean _learningEnabled      = false;

    public static final double LEARNING_RATE     = 0.10;
    public static final double DISCOUNT_FACTOR   = 0.90;

    // private so the class won't accidentally be instantiated, this is a static helper class
    private QLearningBrain() {}

    /**
     * adds the window to the q table if not already there, then returns the double array for it.
     * @param canonicalWindow the canonical or official version of the 4x4 window (pattern). Only one version of the
     *                        window is stored so we don't have to store both a version and its mirror
     * @return array where each slot stores the q-values - the learned score for dropping a disc into one of the cols
     */
    public static double[] getOrCreateQValues(String canonicalWindow)
    {
        _QTable.putIfAbsent(canonicalWindow, new double[4]);

        return _QTable.get(canonicalWindow);
    }

    /**
     * @return the size of the q table
     */
    public static int getPatternCount()
    {
        return _QTable.size();
    }

    /**
     * @return returns a boolean indicating whether learning is enabled or not
     */
    public static boolean isLearningEnabled()
    {
        return _learningEnabled;
    }

    /**
     * Sets if learning is enabled or disabled
     * @param enabled true enables learning, false disables learning
     */
    public static void setLearningEnabled(boolean enabled)
    {
        _learningEnabled = enabled;
    }

    /**
     * Saves the current QTable to the specified file
     * @param file the file to save to
     */
    public static void saveToFile(File file) throws IOException
    {
        try (ObjectOutputStream outputStream = new ObjectOutputStream(new FileOutputStream(file)))
        {
            outputStream.writeObject(_QTable);
        }
    }

    /**
     * Loads a QTable from the specified file.
     * Warnings are suppressed since we know what we are putting into the file, and therefore don't need the
     * warnings created when casting the file being read to a Map (java erases generic types at runtime).
     * @param file The file to save to
     */
    @SuppressWarnings("unchecked")
    public static void loadFromFile(File file) throws IOException, ClassNotFoundException
    {
        try (ObjectInputStream inputStream = new ObjectInputStream(new FileInputStream(file)))
        {
            _QTable = (Map<String, double[]>) inputStream.readObject();
        }
    }

    public static void clearBrain()
    {
        _QTable = new HashMap<>();
    }
}
