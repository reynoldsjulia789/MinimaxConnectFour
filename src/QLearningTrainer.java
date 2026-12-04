import java.io.File;
import java.util.Random;

/**
 * Used to train q learning brain quickly - no UI to slow things down
 */
public class QLearningTrainer
{
    public static void main(String[] args) throws Exception
    {
        int    battleSelfGames, battleMinimaxGames, totalGames;
        int    minSkill, maxSkill, currentSkill;
        int    totalRows, totalCols, chosenCol, landedRow;
        long   startTime;
        double progress, elapsedTime;
        String outputFilename;
        File   outputFile, brainFolder;
        Random random;
        Agent  redAgent, yellowAgent, qLearningAgent, minimaxAgent;
        InputHandler.Disc currTurn, winner;

        brainFolder    = new File("brains");
        outputFilename = "connect4_brain_autotrained.dat";

        battleSelfGames    = 50_000;
        battleMinimaxGames = 5_000;
        totalGames         = battleSelfGames + battleMinimaxGames;

        minSkill = InputHandler.getMinDepth();
        maxSkill = InputHandler.getMaxDepth();

        random = new Random();

        QLearningBrain.setLearningEnabled(true);

        startTime = System.currentTimeMillis();

        for (int game = 1; game <= totalGames; game++)
        {
            boolean isMinimaxPhase = (game > battleSelfGames);

            // Random board size minimax board size capped for speed)
            totalRows = isMinimaxPhase ? (5 + random.nextInt(3)) : (5 + random.nextInt(5));
            totalCols = isMinimaxPhase ? (6 + random.nextInt(3)) : (5 + random.nextInt(6));

            InputHandler.Disc[][] board = new InputHandler.Disc[totalRows][totalCols];

            if (!isMinimaxPhase)
            {
                progress     = (double) game / battleSelfGames;
                currentSkill = minSkill + (int) (progress * (maxSkill - minSkill - 1));

                redAgent     = new JuliaAgentQLearning(currentSkill);
                yellowAgent  = new JuliaAgentQLearning(currentSkill);
            }
            else
            {
                qLearningAgent = new JuliaAgentQLearning(maxSkill - 1);
                minimaxAgent   = new JuliaAgentMinimax(3);

                if (game % 2 == 0)
                {
                    redAgent    = qLearningAgent;
                    yellowAgent = minimaxAgent;
                }
                else
                {
                    redAgent    = minimaxAgent;
                    yellowAgent = qLearningAgent;
                }
            }

            currTurn = (game % 2 == 0) ? InputHandler.Disc.RED : InputHandler.Disc.YELLOW;
            winner   = null;

            while (!InputHandler.isBoardFull(board))
            {
                Agent activeAgent = (currTurn == InputHandler.Disc.RED) ? redAgent : yellowAgent;

                chosenCol = activeAgent.chooseColumn(InputHandler.copyGrid(board), currTurn);
                landedRow = dropDisc(board, chosenCol, currTurn);

                if (InputHandler.isWinningMove(board, landedRow, chosenCol))
                {
                    winner = currTurn;
                    break;
                }

                currTurn = currTurn.opponent();
            }

            rewardIfQLearning(redAgent,    InputHandler.Disc.RED, winner);
            rewardIfQLearning(yellowAgent, InputHandler.Disc.YELLOW, winner);

            if (game % 10_000 == 0 || game == totalGames)
            {
                String phaseLabel = isMinimaxPhase ? "Battle Minimax Agent" : "Battle Self";
                System.out.printf("Game %d/%d [%s] | Unique Patterns: %d%n",
                        game, totalGames, phaseLabel, QLearningBrain.getPatternCount());
            }
        }

        elapsedTime = (System.currentTimeMillis() - startTime);
        System.out.printf("Training finished in %.2f ms!%n", elapsedTime);

        brainFolder.mkdirs();
        outputFile = new File(brainFolder, outputFilename);
        QLearningBrain.saveToFile(outputFile);

        System.out.println("Saved brain to " + outputFile.getAbsolutePath());
    }

    /**
     * handles rewards for q learning agents
     */
    private static void rewardIfQLearning(Agent agent, InputHandler.Disc agentColor, InputHandler.Disc winner)
    {
        if (agent instanceof JuliaAgentQLearning qAgent)
        {
            double reward = (winner == null) ? 0.1 : (winner == agentColor ? 1.0 : -1.0);
            qAgent.learnFromOutcome(reward);
        }
    }

    /**
     * drops disc in board
     */
    private static int dropDisc(InputHandler.Disc[][] board, int col, InputHandler.Disc discColor)
    {
        for (int row = board.length - 1; row >= 0; row--)
        {
            if (board[row][col] == null)
            {
                board[row][col] = discColor;
                return row;
            }
        }

        return -1;
    }
}
