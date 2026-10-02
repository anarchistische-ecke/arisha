// @vitest-environment jsdom
import '@testing-library/jest-dom/vitest'
import { cleanup, fireEvent, render, screen } from '@testing-library/react'
import { createRef } from 'react'
import { afterEach, expect, it, vi } from 'vitest'
import { RegistryTable, type RegistryTableHandle } from './RegistryTable'

afterEach(cleanup)

function table(order = ['identity', 'serial'], ref = createRef<RegistryTableHandle>()) {
  const onOpen = vi.fn(), onToggle = vi.fn()
  const view = <RegistryTable ref={ref} label="Реестр" style={{ width: 600 }} density="COMPACT" onOpen={onOpen} onToggle={onToggle}>
    <thead><tr>{order.map(id => <th key={id}>{id}</th>)}</tr></thead>
    <tbody>{['one', 'two', 'three', 'four'].map(id => <tr key={id} data-record-id={id}>{order.map(column => <td key={column} data-column={column}>
      {id} {column}{column === 'identity' && <button>Открыть {id}</button>}
    </td>)}</tr>)}</tbody>
  </RegistryTable>
  return { view, onOpen, onToggle, ref }
}
function cell(row: number, column: number) { return screen.getAllByRole('row')[row + 1].querySelectorAll('td')[column] }

it('moves by cell, clamps boundaries and uses the viewport for Page Up/Down', () => {
  render(table().view)
  const viewport = screen.getByRole('table').parentElement!
  Object.defineProperty(viewport, 'clientHeight', { value: 60 })
  screen.getAllByRole('row').slice(1).forEach(row => { vi.spyOn(row, 'getBoundingClientRect').mockReturnValue({ height: 20 } as DOMRect) })
  cell(0, 0).focus()
  fireEvent.keyDown(cell(0, 0), { key: 'ArrowRight' })
  expect(cell(0, 1)).toHaveFocus()
  fireEvent.keyDown(cell(0, 1), { key: 'ArrowDown' })
  expect(cell(1, 1)).toHaveFocus()
  fireEvent.keyDown(cell(1, 1), { key: 'PageDown' })
  expect(cell(3, 1)).toHaveFocus()
  fireEvent.keyDown(cell(3, 1), { key: 'PageUp' })
  expect(cell(0, 1)).toHaveFocus()
  fireEvent.keyDown(cell(0, 1), { key: 'Home', ctrlKey: true })
  expect(cell(0, 0)).toHaveFocus()
  fireEvent.keyDown(cell(0, 0), { key: 'ArrowLeft' })
  expect(cell(0, 0)).toHaveFocus()
  fireEvent.keyDown(cell(0, 0), { key: 'End', ctrlKey: true })
  expect(cell(3, 1)).toHaveFocus()
  expect(screen.getAllByRole('cell').filter(cell => cell.tabIndex === 0)).toHaveLength(1)
})

it('opens and selects only plain cells once, leaving native controls and modified keys alone', () => {
  const fixture = table()
  render(fixture.view)
  fireEvent.keyDown(cell(1, 1), { key: 'Enter' })
  fireEvent.keyDown(cell(1, 1), { key: 'Enter', repeat: true })
  fireEvent.keyDown(cell(1, 1), { key: ' ' })
  fireEvent.keyDown(cell(1, 1), { key: ' ', repeat: true })
  fireEvent.keyDown(cell(1, 1), { key: ' ', altKey: true })
  const button = screen.getByRole('button', { name: 'Открыть two' })
  button.focus()
  fireEvent.keyDown(button, { key: 'Enter' })
  fireEvent.keyDown(button, { key: 'ArrowDown' })
  expect(button).toHaveFocus()
  expect(fixture.onOpen).toHaveBeenCalledExactlyOnceWith('two')
  expect(fixture.onToggle).toHaveBeenCalledExactlyOnceWith('two')
})

it('restores the record and logical column after reordering with both scroll offsets', () => {
  const fixture = table()
  const rendered = render(fixture.view)
  const viewport = screen.getByRole('table').parentElement!
  cell(1, 1).focus()
  viewport.scrollLeft = 120; viewport.scrollTop = 30
  fixture.ref.current!.capture()
  viewport.scrollLeft = 0; viewport.scrollTop = 0
  fixture.ref.current!.restore()
  rendered.rerender(table(['serial', 'identity'], fixture.ref).view)
  expect(cell(1, 0)).toHaveFocus()
  expect(viewport.scrollLeft).toBe(120)
  expect(viewport.scrollTop).toBe(30)
})

it('returns to an external selection-review opener and leaves an empty table without cell tab stops', () => {
  const fixture = table()
  const rendered = render(<><button>Выбранная запись</button>{fixture.view}</>)
  const opener = screen.getByRole('button', { name: 'Выбранная запись' })
  opener.focus()
  fixture.ref.current!.capture()
  cell(0, 1).focus()
  fixture.ref.current!.restore()
  rendered.rerender(<><button>Выбранная запись</button>{table(['identity', 'serial'], fixture.ref).view}</>)
  expect(opener).toHaveFocus()
  rendered.rerender(<RegistryTable ref={fixture.ref} label="Пустой реестр" style={{ width: 600 }} density="COMPACT" onOpen={vi.fn()} onToggle={vi.fn()}><tbody><tr><td>Нет записей</td></tr></tbody></RegistryTable>)
  expect(screen.getByRole('cell')).not.toHaveAttribute('tabindex')
})
