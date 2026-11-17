/*
 * Copyright 2026 Ritense BV, the Netherlands.
 *
 * Licensed under EUPL, Version 1.2 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * https://joinup.ec.europa.eu/collection/eupl/eupl-text-eupl-12
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" basis,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
import {useTranslation} from 'react-i18next'
import type {Editor} from '@tiptap/react'
import {useEditorState} from '@tiptap/react'
import {Dropdown} from '@carbon/react'
import {
    Link as LinkIcon,
    ListBulleted,
    ListNumbered,
    TextBold,
    TextItalic,
    TextUnderline,
    TrashCan,
} from '@carbon/react/icons'

interface EditorToolbarProps {
    editor: Editor
    disabled: boolean
}

type BlockStyle = {id: string; label: string}

/**
 * The toolbar, built out of Carbon rather than Tiptap's own UI package, which still works best
 * on React 18 where this app is on 19.
 */
export function EditorToolbar({editor, disabled}: EditorToolbarProps) {
    const {t} = useTranslation()

    // Tiptap v3 no longer re-renders on every transaction, so an active-state read outside
    // `useEditorState` would show the formatting of wherever the caret last happened to be.
    const marks = useEditorState({
        editor,
        selector: ({editor: current}) => ({
            bold: current.isActive('bold'),
            italic: current.isActive('italic'),
            underline: current.isActive('underline'),
            bulletList: current.isActive('bulletList'),
            orderedList: current.isActive('orderedList'),
            link: current.isActive('link'),
            heading1: current.isActive('heading', {level: 1}),
            heading2: current.isActive('heading', {level: 2}),
            heading3: current.isActive('heading', {level: 3}),
        }),
    })

    const styles: BlockStyle[] = [
        {id: 'paragraph', label: t('caseDetail.editor.styles.paragraph')},
        {id: 'heading1', label: t('caseDetail.editor.styles.heading1')},
        {id: 'heading2', label: t('caseDetail.editor.styles.heading2')},
        {id: 'heading3', label: t('caseDetail.editor.styles.heading3')},
    ]
    const selectedStyle =
        (marks.heading1 && styles[1]) ||
        (marks.heading2 && styles[2]) ||
        (marks.heading3 && styles[3]) ||
        styles[0]

    const applyStyle = (style: BlockStyle | null | undefined) => {
        if (!style) return
        const chain = editor.chain().focus()
        if (style.id === 'paragraph') chain.setParagraph().run()
        else chain.setHeading({level: Number(style.id.slice(-1)) as 1 | 2 | 3}).run()
    }

    const setLink = () => {
        const current = editor.getAttributes('link').href as string | undefined
        const href = window.prompt(t('caseDetail.editor.linkPrompt'), current ?? 'https://')
        if (href === null) return
        if (href.trim() === '') {
            editor.chain().focus().unsetLink().run()
            return
        }
        editor.chain().focus().extendMarkRange('link').setLink({href: href.trim()}).run()
    }

    return (
        <div className="editor-toolbar" role="toolbar" aria-label={t('caseDetail.editor.toolbarLabel')}>
            <Dropdown
                id="editor-block-style"
                className="editor-toolbar__style"
                size="sm"
                titleText=""
                label={t('caseDetail.editor.styles.paragraph')}
                items={styles}
                itemToString={(item: BlockStyle | null) => item?.label ?? ''}
                selectedItem={selectedStyle}
                disabled={disabled}
                onChange={({selectedItem}: {selectedItem?: BlockStyle | null}) =>
                    applyStyle(selectedItem)
                }
            />

            <span className="editor-toolbar__divider" aria-hidden="true" />

            <ToolbarButton
                label={t('caseDetail.editor.bold')}
                active={marks.bold}
                disabled={disabled}
                onClick={() => editor.chain().focus().toggleBold().run()}
            >
                <TextBold size={16} />
            </ToolbarButton>
            <ToolbarButton
                label={t('caseDetail.editor.italic')}
                active={marks.italic}
                disabled={disabled}
                onClick={() => editor.chain().focus().toggleItalic().run()}
            >
                <TextItalic size={16} />
            </ToolbarButton>
            <ToolbarButton
                label={t('caseDetail.editor.underline')}
                active={marks.underline}
                disabled={disabled}
                onClick={() => editor.chain().focus().toggleUnderline().run()}
            >
                <TextUnderline size={16} />
            </ToolbarButton>

            <span className="editor-toolbar__divider" aria-hidden="true" />

            <ToolbarButton
                label={t('caseDetail.editor.bulletList')}
                active={marks.bulletList}
                disabled={disabled}
                onClick={() => editor.chain().focus().toggleBulletList().run()}
            >
                <ListBulleted size={16} />
            </ToolbarButton>
            <ToolbarButton
                label={t('caseDetail.editor.orderedList')}
                active={marks.orderedList}
                disabled={disabled}
                onClick={() => editor.chain().focus().toggleOrderedList().run()}
            >
                <ListNumbered size={16} />
            </ToolbarButton>

            <span className="editor-toolbar__divider" aria-hidden="true" />

            <ToolbarButton
                label={t('caseDetail.editor.link')}
                active={marks.link}
                disabled={disabled}
                onClick={setLink}
            >
                <LinkIcon size={16} />
            </ToolbarButton>
            <ToolbarButton
                label={t('caseDetail.editor.clearFormatting')}
                active={false}
                disabled={disabled}
                onClick={() => editor.chain().focus().unsetAllMarks().clearNodes().run()}
            >
                <TrashCan size={16} />
            </ToolbarButton>
        </div>
    )
}

interface ToolbarButtonProps {
    label: string
    active: boolean
    disabled: boolean
    onClick: () => void
    children: React.ReactNode
}

function ToolbarButton({label, active, disabled, onClick, children}: ToolbarButtonProps) {
    return (
        <button
            type="button"
            className={`editor-toolbar__button${active ? ' editor-toolbar__button--active' : ''}`}
            title={label}
            aria-label={label}
            aria-pressed={active}
            disabled={disabled}
            // The editor loses its selection on blur, so a button that took focus first would
            // format nothing.
            onMouseDown={(event) => event.preventDefault()}
            onClick={onClick}
        >
            {children}
        </button>
    )
}
