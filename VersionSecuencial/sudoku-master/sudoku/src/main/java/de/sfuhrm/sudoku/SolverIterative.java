// SolverIterative.java
package de.sfuhrm.sudoku;

import java.util.*;
import java.util.concurrent.*;

public class SolverIterative {

    // Clase para representar una tarea de búsqueda
    private static class SearchTask implements Comparable<SearchTask> {
        final CachedGameMatrixImpl riddle;
        final int freeCells;
        final int priority; // Basado en MRV

        SearchTask(CachedGameMatrixImpl riddle, int freeCells) {
            this.riddle = riddle;
            this.freeCells = freeCells;

            // Calcular prioridad (menor número de opciones = mayor prioridad)
            CellIndex cell = new CellIndex();
            GameMatrixImpl.FreeCellResult result = riddle.findLeastFreeCell(cell);
            if (result == GameMatrixImpl.FreeCellResult.FOUND) {
                int mask = riddle.getFreeMask(cell.row, cell.column);
                this.priority = Integer.bitCount(mask);
            } else {
                this.priority = Integer.MAX_VALUE;
            }
        }

        @Override
        public int compareTo(SearchTask other) {
            return Integer.compare(this.priority, other.priority);
        }
    }

    private final GameSchema schema;
    private final List<GameMatrix> solutions;
    private final int limit;
    private final int numThreads;

    public SolverIterative(GameMatrix solveMe) {
        this(solveMe, 1, Runtime.getRuntime().availableProcessors());
    }

    public SolverIterative(GameMatrix solveMe, int limit, int numThreads) {
        this.schema = solveMe.getSchema();
        this.limit = limit;
        this.numThreads = numThreads;
        this.solutions = Collections.synchronizedList(new ArrayList<>());

        // Crear tarea inicial
        CachedGameMatrixImpl initial = new CachedGameMatrixImpl(schema);
        initial.setAll(solveMe.getArray());
    }

    public List<GameMatrix> solve() {
        // Cola de prioridad concurrente (ordenada por MRV)
        PriorityBlockingQueue<SearchTask> taskQueue = new PriorityBlockingQueue<>();

        // Crear tarea inicial
        CachedGameMatrixImpl initial = new CachedGameMatrixImpl(schema);
        int freeCells = schema.getTotalFields() - initial.getSetCount();
        taskQueue.offer(new SearchTask(initial, freeCells));

        // Crear pool de hilos
        ExecutorService executor = Executors.newFixedThreadPool(numThreads);
        CountDownLatch latch = new CountDownLatch(numThreads);

        // Crear workers
        for (int i = 0; i < numThreads; i++) {
            executor.submit(() -> {
                try {
                    worker(taskQueue);
                } finally {
                    latch.countDown();
                }
            });
        }

        // Esperar a que terminen
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }

        executor.shutdown();
        return Collections.unmodifiableList(solutions);
    }

    private void worker(PriorityBlockingQueue<SearchTask> taskQueue) {
        while (solutions.size() < limit) {
            SearchTask task = taskQueue.poll();
            if (task == null) {
                // No hay más tareas
                break;
            }

            processTask(task, taskQueue);
        }
    }

    private void processTask(SearchTask task, PriorityBlockingQueue<SearchTask> taskQueue) {
        if (task.freeCells == 0) {
            // Solución encontrada
            if (solutions.size() < limit) {
                GameMatrix solution = new GameMatrixImpl(schema);
                solution.setAll(task.riddle.getArray());
                solutions.add(solution);
            }
            return;
        }

        // Encontrar celda con menos opciones
        CellIndex cell = new CellIndex();
        GameMatrixImpl.FreeCellResult result = task.riddle.findLeastFreeCell(cell);

        if (result != GameMatrixImpl.FreeCellResult.FOUND) {
            return;
        }

        int freeMask = task.riddle.getFreeMask(cell.row, cell.column);
        int freeBits = Integer.bitCount(freeMask);

        // Generar nuevas tareas para cada opción
        for (int bit = 0; bit < freeBits; bit++) {
            if (solutions.size() >= limit) break;

            int number = Creator.getSetBitOffset(freeMask, bit);

            // Crear copia y nueva tarea
            CachedGameMatrixImpl newRiddle = task.riddle.clone();
            newRiddle.set(cell.row, cell.column, (byte) number);

            SearchTask newTask = new SearchTask(newRiddle, task.freeCells - 1);
            taskQueue.offer(newTask);
        }
    }
}