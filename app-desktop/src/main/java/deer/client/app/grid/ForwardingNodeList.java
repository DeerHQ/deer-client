package deer.client.app.grid;

import java.util.Collection;
import java.util.Iterator;
import java.util.List;
import java.util.ListIterator;
import javafx.beans.InvalidationListener;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.scene.Node;

/**
 * Una lista osservabile di nodi che passa ogni chiamata a un'altra. Chi la estende
 * ridefinisce solo le operazioni che vuole cambiare: serve a
 * {@link VisibleCellsRow} e a {@link SteadyHeaderTableSkin}, che danno alla
 * skin di JavaFX la lista dei figli di un nodo con una sola operazione diversa.
 */
abstract class ForwardingNodeList implements ObservableList<Node> {
    private final ObservableList<Node> real;

    ForwardingNodeList(ObservableList<Node> real) {
        this.real = real;
    }

    /** La lista vera. Chi rimanda un'operazione la completa qui, prima che un'altra la legga. */
    protected ObservableList<Node> real() {
        return real;
    }

    @Override
    public boolean setAll(Collection<? extends Node> wanted) {
        return real().setAll(wanted);
    }

    @Override
    public boolean setAll(Node... wanted) {
        return setAll(List.of(wanted));
    }

    @Override
    public void addListener(ListChangeListener<? super Node> listener) {
        real().addListener(listener);
    }

    @Override
    public void removeListener(ListChangeListener<? super Node> listener) {
        real().removeListener(listener);
    }

    @Override
    public void addListener(InvalidationListener listener) {
        real().addListener(listener);
    }

    @Override
    public void removeListener(InvalidationListener listener) {
        real().removeListener(listener);
    }

    @Override
    public boolean addAll(Node... nodes) {
        return real().addAll(nodes);
    }

    @Override
    public boolean removeAll(Node... nodes) {
        return real().removeAll(nodes);
    }

    @Override
    public boolean retainAll(Node... nodes) {
        return real().retainAll(nodes);
    }

    @Override
    public void remove(int from, int to) {
        real().remove(from, to);
    }

    @Override
    public int size() {
        return real().size();
    }

    @Override
    public boolean isEmpty() {
        return real().isEmpty();
    }

    @Override
    public boolean contains(Object o) {
        return real().contains(o);
    }

    @Override
    public Iterator<Node> iterator() {
        return real().iterator();
    }

    @Override
    public Object[] toArray() {
        return real().toArray();
    }

    @Override
    public <A> A[] toArray(A[] a) {
        return real().toArray(a);
    }

    @Override
    public boolean add(Node node) {
        return real().add(node);
    }

    @Override
    public boolean remove(Object o) {
        return real().remove(o);
    }

    @Override
    public boolean containsAll(Collection<?> c) {
        return real().containsAll(c);
    }

    @Override
    public boolean addAll(Collection<? extends Node> c) {
        return real().addAll(c);
    }

    @Override
    public boolean addAll(int index, Collection<? extends Node> c) {
        return real().addAll(index, c);
    }

    @Override
    public boolean removeAll(Collection<?> c) {
        return real().removeAll(c);
    }

    @Override
    public boolean retainAll(Collection<?> c) {
        return real().retainAll(c);
    }

    @Override
    public void clear() {
        real().clear();
    }

    @Override
    public Node get(int index) {
        return real().get(index);
    }

    @Override
    public Node set(int index, Node node) {
        return real().set(index, node);
    }

    @Override
    public void add(int index, Node node) {
        real().add(index, node);
    }

    @Override
    public Node remove(int index) {
        return real().remove(index);
    }

    @Override
    public int indexOf(Object o) {
        return real().indexOf(o);
    }

    @Override
    public int lastIndexOf(Object o) {
        return real().lastIndexOf(o);
    }

    @Override
    public ListIterator<Node> listIterator() {
        return real().listIterator();
    }

    @Override
    public ListIterator<Node> listIterator(int index) {
        return real().listIterator(index);
    }

    @Override
    public List<Node> subList(int from, int to) {
        return real().subList(from, to);
    }

    @Override
    public boolean equals(Object o) {
        return o == this || real().equals(o);
    }

    @Override
    public int hashCode() {
        return real().hashCode();
    }

    @Override
    public String toString() {
        return real().toString();
    }
}
